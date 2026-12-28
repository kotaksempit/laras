package com.kotaksempit.laras.sync

import com.kotaksempit.laras.hex
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

private const val START = "00 11 00 00 00"
private const val ABORT = "03 11 00 00 00"
private const val END = "04 11 00 00 00"

@OptIn(ExperimentalCoroutinesApi::class)
class BulkTransferTest {
    private fun data(bytes: ByteArray) = BulkPacket(false, bytes)
    private fun reply(s: String) = BulkPacket(true, hex(s))

    /** Runs a transfer that must work, and checks what reached `save`. */
    private suspend fun TestScope.assertSaved(vararg packets: BulkPacket) {
        val bulk = FakeBulk(*packets)
        var saved: ByteArray? = null
        val size = bulk.transfer(CATEGORY_STEPS) { saved = it; bulk.events += "save"; true }
        assertEquals(18, size)
        assertArrayEquals(STEPS_RECORD, saved)
        assertEquals(listOf(START, "save", END), bulk.events)
    }

    /** Runs a transfer that must fail without saving or confirming anything. */
    private suspend fun assertAborted(bulk: FakeBulk): Throwable {
        val e = runCatching { bulk.transfer(CATEGORY_STEPS) { bulk.events += "save"; true } }.exceptionOrNull()
        assertEquals(listOf(START, ABORT), bulk.events)
        return e!!
    }

    @Test fun savesThenEnds() = runTest { assertSaved(STEPS_REPLY, data(STEPS_RECORD)) }

    @Test fun splitData() = runTest {
        assertSaved(STEPS_REPLY, data(STEPS_RECORD.copyOf(10)), data(STEPS_RECORD.copyOfRange(10, 18)))
    }

    @Test fun dataBeforeReply() = runTest { assertSaved(data(STEPS_RECORD), STEPS_REPLY) }

    @Test fun otherCategoryIgnored() = runTest { assertSaved(reply("00 32 03 00 00 01 00"), STEPS_REPLY, data(STEPS_RECORD)) }

    @Test fun failedSaveAborts() = runTest {
        val bulk = FakeBulk(STEPS_REPLY, data(STEPS_RECORD))
        val e = runCatching { bulk.transfer(CATEGORY_STEPS) { error("disk full") } }.exceptionOrNull()
        assertEquals("disk full", e?.message)
        assertEquals(listOf(START, ABORT), bulk.events)
    }

    @Test fun tooMuchDataAborts() = runTest { assertAborted(FakeBulk(STEPS_REPLY, data(STEPS_RECORD + 0))) }

    @Test fun silenceAborts() = runTest {
        assertEquals("no more data after 0 bytes", assertAborted(FakeBulk()).message)
        assertEquals(30_000L, currentTime)
    }

    @Test fun slowButSteadyDataArrives() = runTest {
        val pieces = STEPS_RECORD.map { data(byteArrayOf(it)) }.toTypedArray()
        val bulk = FakeBulk(STEPS_REPLY, *pieces).also { it.beforePacket = { delay(5_000) } }
        bulk.transfer(CATEGORY_STEPS) { bulk.events += "save"; true }
        assertEquals(listOf(START, "save", END), bulk.events)
    }

    @Test fun endlessDataAborts() = runTest {
        val junk = Array(1000) { reply("00 32 00 00 00 00 00") }
        assertAborted(FakeBulk(*junk).also { it.beforePacket = { delay(1_000) } })
        assertEquals(180_000L, currentTime)
    }

    @Test fun refusalAborts() = runTest {
        assertAborted(FakeBulk(reply(ABORT)))
        assertEquals(0L, currentTime)
    }

    @Test fun shortReplyAborts() = runTest { assertAborted(FakeBulk(reply("00 11"))) }

    @Test fun cancelledAborts() = runTest {
        val bulk = FakeBulk(STEPS_REPLY)
        val job = launch { bulk.transfer(CATEGORY_STEPS) { bulk.events += "save"; true } }
        runCurrent()
        job.cancelAndJoin()
        assertEquals(listOf(START, ABORT), bulk.events)
    }

    @Test fun unconfirmedAborts() = runTest {
        val bulk = FakeBulk(STEPS_REPLY, data(STEPS_RECORD))
        assertEquals(18, bulk.transfer(CATEGORY_STEPS) { false })
        assertEquals(listOf(START, ABORT), bulk.events)
    }

    @Test fun failedEndIsNotAborted() = runTest {
        val bulk = FakeBulk(STEPS_REPLY, data(STEPS_RECORD)).also { it.failing = END }
        val e = runCatching { bulk.transfer(CATEGORY_STEPS) { bulk.events += "save"; true } }.exceptionOrNull()
        assertEquals("request failed", e?.message)
        assertEquals(listOf(START, "save", END), bulk.events)
    }

    @Test fun failedAbortKeepsTheFirstError() = runTest {
        val bulk = FakeBulk(STEPS_REPLY, data(STEPS_RECORD)).also { it.failing = ABORT }
        val e = runCatching { bulk.transfer(CATEGORY_STEPS) { error("disk full") } }.exceptionOrNull()
        assertEquals("disk full", e?.message)
    }

    private fun fixed(vararg pieces: ByteArray) = FakeBulk(*pieces.map(::data).toTypedArray())

    /** Recorded from Casio's app: the size goes with each command, and the watch replies nothing. */
    @Test fun fixedSizeIsNamedAndNotAnnounced() = runTest {
        val record = ByteArray(414) { it.toByte() }
        val bulk = fixed(record.copyOf(244), record.copyOfRange(244, 414))
        var saved: ByteArray? = null
        assertEquals(414, bulk.transfer(CATEGORY_STATUS, 414) { saved = it; bulk.events += "save"; true })
        assertArrayEquals(record, saved)
        assertEquals(listOf("00 05 9E 01 00", "save", "04 05 9E 01 00"), bulk.events)
    }

    private suspend fun assertFixedKept(bulk: FakeBulk, save: suspend (ByteArray) -> Boolean = { bulk.events += "save"; true }): Throwable? {
        val e = runCatching { bulk.transfer(CATEGORY_STATUS, 414, save) }.exceptionOrNull()
        assertEquals(listOf("00 05 9E 01 00", "03 05 9E 01 00"), bulk.events)
        return e
    }

    @Test fun fixedSizeCutOffIsLeftOnTheWatch() = runTest {
        assertFixedKept(fixed(ByteArray(244)))
        assertEquals(5_000L, currentTime)
    }

    @Test fun fixedSizeRefused() = runTest { assertEquals("transfer refused", assertFixedKept(fixed(hex("03 00")))?.message) }

    @Test fun fixedSizeNotSavedIsLeftOnTheWatch() = runTest { assertEquals("disk full", assertFixedKept(fixed(ByteArray(414))) { error("disk full") }?.message) }
}
