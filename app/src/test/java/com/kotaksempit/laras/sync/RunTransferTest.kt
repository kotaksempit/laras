package com.kotaksempit.laras.sync

import com.kotaksempit.laras.protocol.recorded
import com.kotaksempit.laras.toHex
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

private const val HEADER_1 = 0x46A100
private const val HEADER_2 = 0x46A200
private const val LOG_1 = 0x47A000
private const val LOG_2 = 0x47C000
private const val LOG_1_MORE = 0x47E000
private const val ABORT = "R 03 1C 00 00 00 00 00 00 00 00"
private val START_1: Instant = Instant.parse("2026-12-23T04:03:13Z")
private val START_2: Instant = Instant.parse("2026-12-23T04:21:12Z")

class RunTransferTest {
    private val watch = FakeRunWatch()
    private val saved = mutableListOf<RawRun>()
    private val notes = mutableListOf<String>()

    private suspend fun read(known: Set<Instant> = emptySet(), interrupted: () -> Boolean = { false }) =
        watch.readRuns({ it in known }, interrupted, { notes += it }) { saved += it }

    private suspend fun failure(interrupted: () -> Boolean = { false }) = runCatching { read(interrupted = interrupted) }.exceptionOrNull()

    @Test fun crcOfKnownText() = assertEquals(0x2189, crc16("123456789".toByteArray(), 0, 9))

    @Test fun readsBothRuns() = runTest {
        assertEquals(2, read())
        assertEquals(listOf(START_1, START_2), saved.map { it.header.start })
        assertEquals(listOf(30, 89), saved.map { it.samples.size })
        assertEquals(listOf(1, 1), saved.map { it.laps.size })
        assertTrue(saved.all { it.complete })
    }

    @Test fun keepsTheBlocks() = runTest {
        read()
        assertEquals(setOf("header", "log-0", "laps-0"), saved[1].blocks.keys)
        assertArrayEquals(recorded("run2-log"), saved[1].blocks["log-0"])
    }

    @Test fun skipsKnownRuns() = runTest {
        assertEquals(1, read(known = setOf(START_1)))
        assertEquals(listOf(START_2), saved.map { it.header.start })
        assertFalse(LOG_1 in watch.reads)
    }

    @Test fun newestKnownMeansNothingToDo() = runTest {
        assertEquals(0, read(known = setOf(START_1, START_2)))
        assertEquals(listOf(HEADER_2), watch.reads)
    }

    @Test fun emptyWatch() = runTest { assertEquals(0, FakeRunWatch(slots = 0).readRuns({ false }, { false }, {}) { saved += it }) }

    @Test fun busyThrowsRunsBusy() = runTest {
        watch.busy = 1
        assertTrue(failure() is RunsBusy)
        assertEquals(ABORT, watch.sent.last())
    }

    @Test fun badChecksumIsAskedAgain() = runTest {
        watch.damaged[LOG_1] = 1
        assertEquals(2, read())
        assertEquals(2, watch.reads.count { it == LOG_1 })
        assertEquals(30, saved[0].samples.size)
    }

    @Test fun twoBadChecksumsGiveUp() = runTest {
        watch.damaged[LOG_2] = 2
        assertTrue(failure()!!.message!!.contains("checksum"))
        assertEquals(listOf(START_1), saved.map { it.header.start }) // the sound one is kept
    }

    @Test fun dropSavesNothing() = runTest {
        watch.dropAt = LOG_1
        assertEquals("dropped", failure()?.message)
        assertEquals(0, saved.size)
    }

    /** 14 s on the owner's watch on 2026-12-23, over its slow connection. */
    @Test fun slowAnswerWhileOpeningIsWaitedFor() = runTest {
        watch.speedDelayMs = 20_000
        assertEquals(2, read())
    }

    @Test fun silenceGivesUp() = runTest {
        watch.onRead = { if (it == LOG_1) awaitCancellation() }
        assertTrue(failure() != null)
        assertEquals(ABORT, watch.sent.last())
    }

    /** Nothing was asked for yet that has to be put back, so an abort is enough. */
    @Test fun interruptedWhileAgreeingOnTheSpeed() = runTest {
        watch.speedDelayMs = 9_000
        val from = currentTime
        val e = runCatching { watch.readRuns({ false }, { false }, { notes += it }, interruption = { delay(2_000) }) { saved += it } }.exceptionOrNull()
        assertTrue(e is RunsInterrupted)
        assertEquals(2_000L, currentTime - from)
        assertEquals("R 03 1C 00 00 00 00 00 00 00 00", watch.sent.last())
        assertFalse(watch.sent.any { it.startsWith("D 04 01") })
    }

    @Test fun interruptedBetweenBlocks() = runTest {
        assertTrue(failure { LOG_2 in watch.reads } is RunsInterrupted)
        assertEquals(listOf(START_1), saved.map { it.header.start })
        assertEquals(LOG_2, watch.reads.last())
        assertEquals(ABORT, watch.sent.last())
    }

    @Test fun alwaysAbortsAndNeverMarks() = runTest {
        read()
        assertEquals(ABORT, watch.sent.last())
        assertFalse(watch.sent.any { it.startsWith("R 04 1C") }) // "done"
        assertFalse(watch.sent.any { it.startsWith("D 07") || (it.startsWith("R 07") && it.length > 2 + 10 * 3) })
    }

    @Test fun blockLoopEnds() = runTest {
        watch.change(LOG_2, 6, "00 C0 47 00") // points at itself
        assertEquals(2, read())
        assertFalse(saved[1].complete)
        assertEquals(1, watch.reads.count { it == LOG_2 })
    }

    @Test fun severalBlocks() = runTest {
        watch.change(LOG_1, 6, "00 C0 47 00") // the first run continues in the second one's log
        watch.change(HEADER_1, 132, "41 03 00 00") // 210 + 623 bytes
        read()
        assertEquals(119, saved[0].samples.size)
        assertTrue(saved[0].complete)
        assertEquals(setOf("header", "log-0", "log-1", "laps-0"), saved[0].blocks.keys)
    }

    /** A run whose log goes on in a block that no header points at, as after about 19 minutes. */
    private fun longRun() {
        watch.memory[LOG_1_MORE] = recorded("run2-log")
        watch.change(LOG_1, 6, "00 E0 47 00")
        watch.change(HEADER_1, 132, "41 03 00 00") // 210 + 623 bytes
    }

    @Test fun chainIsClosedOnlyAfterItsLastBlock() = runTest {
        longRun()
        assertEquals(2, read())
        assertEquals(119, saved[0].samples.size)
        assertTrue(saved[0].complete)
        val log = watch.sent.filter { it.startsWith("R 00 1F") || it.startsWith("R 04 1F") }.map { it.take(16) }
        assertEquals(listOf("R 00 1F 00 A0 47", "R 00 1F 00 E0 47", "R 04 1F 00 00 00", "R 00 1F 00 C0 47", "R 04 1F 00 00 00"), log)
    }

    @Test fun damagedFurtherBlockIsAskedAgainWithinItsChain() = runTest {
        longRun()
        watch.damaged[LOG_1_MORE] = 1
        assertEquals(2, read())
        assertEquals(2, watch.reads.count { it == LOG_1_MORE })
        assertTrue(saved[0].complete)
    }

    @Test fun endlessBlockIsStoppedAtOnce() = runTest {
        watch.endlessAt = LOG_2
        assertEquals("the watch sent too much", failure()?.message)
        assertTrue("${testScheduler.currentTime}", testScheduler.currentTime < 20_000)
        assertTrue("R 03 1F 00 00 00 00 00 00 00 00" in watch.sent) // the only thing that stops it
        assertEquals(listOf(START_1), saved.map { it.header.start })
        assertEquals(ABORT, watch.sent.last())
    }

    @Test fun missingDataIsNotComplete() = runTest {
        watch.change(HEADER_1, 132, "D9 00 00 00") // one line more than the block holds
        read()
        assertEquals(listOf(false, true), saved.map { it.complete })
    }

    @Test fun unreadableHeaderDoesNotStopTheOthers() = runTest {
        watch.change(HEADER_1, 149, "FF FF")
        assertEquals(1, read())
        assertEquals(listOf(START_2), saved.map { it.header.start })
        assertTrue(notes.toString(), notes.any { "slot 0" in it })
    }

    @Test fun soundBlocksBeforeABadOneAreKept() = runTest {
        watch.change(LOG_1, 6, "00 C0 47 00")
        watch.change(LOG_2, 1, "FF FF")
        watch.change(HEADER_1, 132, "41 03 00 00")
        read()
        assertEquals(30, saved[0].samples.size)
        assertFalse(saved[0].complete)
    }

    @Test fun unreadableRunIsKeptAsReceived() = runTest {
        watch.change(LOG_1, 1, "FF FF")
        assertEquals(2, read())
        assertFalse(saved[0].complete)
        assertTrue("log-0" in saved[0].blocks)
    }

    @Test fun fullWatchReadsEveryHeader() = runTest {
        val full = FakeRunWatch(slots = 100)
        full.readRuns({ true }, { false }, {}) { saved += it }
        assertEquals(100, full.reads.size) // places are reused, so order says nothing
    }

    @Test fun requestBytes() = runTest {
        read()
        assertEquals("R 00 1C 00 00 00 00 00 00 00 00", watch.sent[0])
        assertTrue("R 00 1D 00 A0 46 00 00 01 00 00" in watch.sent)
        assertTrue("R 00 1F 00 C0 47 00 00 10 00 00" in watch.sent)
        assertEquals("D ${ByteArray(3).toHex()}", watch.sent[1])
    }
}
