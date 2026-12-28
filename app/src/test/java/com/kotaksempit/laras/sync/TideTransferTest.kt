package com.kotaksempit.laras.sync

import com.kotaksempit.laras.protocol.tideRecord
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

private const val START = "R 00 23 F1 03 00"
private const val ABORT = "R 03 23 00 00 00"

@OptIn(ExperimentalCoroutinesApi::class)
class TideTransferTest {
    private val record = tideRecord("kelang")
    private val watch = FakeTideWatch()

    private suspend fun failure(): Throwable = runCatching { watch.sendTide(record) }.exceptionOrNull()!!

    @Test fun asCasiosAppDoesIt() = runTest {
        watch.sendTide(record)
        assertArrayEquals(record, watch.records.single())
        assertEquals(START, watch.sent.first())
        assertEquals("R 04 23 00 00 00", watch.sent.last())
        assertEquals(listOf(439, 439, 134), watch.sent.filter { it.startsWith("D 05") }.map { it.split(" ").size - 1 })
        assertEquals(1_200L, currentTime) // the watch gets time for each piece
    }

    @Test fun busy() = runTest {
        watch.refusals = 1
        assertEquals(4, (failure() as TideRefused).reason)
        assertEquals(listOf(START, "D 03 00"), watch.sent)
    }

    @Test fun silentAtTheStart() = runTest {
        watch.deafTo = "00"
        assertEquals("no answer", failure().message)
        assertEquals(listOf(START, ABORT), watch.sent)
        assertEquals(15_000L, currentTime)
    }

    @Test fun silentAtTheEnd() = runTest {
        watch.deafTo = "05"
        assertEquals("no answer", failure().message)
        assertEquals(ABORT, watch.sent.last())
    }

    @Test fun stoppedByTheWatch() = runTest {
        watch.ending = "03 23 00 00 00 00 00"
        assertEquals("stopped by the watch", failure().message)
        assertEquals(ABORT, watch.sent.last())
    }

    private suspend fun TestScope.badSize(size: String) {
        watch.size = size
        assertEquals("unusable size", failure().message)
        assertEquals(listOf(START, ABORT), watch.sent)
        assertEquals(0L, currentTime)
    }

    @Test fun sizeTooSmall() = runTest { badSize("02 04 00") }
    @Test fun sizeTooLarge() = runTest { badSize("02 05 02") }

    @Test fun cancelledAborts() = runTest {
        watch.deafTo = "00"
        val job = launch { watch.sendTide(record) }
        runCurrent()
        job.cancelAndJoin()
        assertEquals(listOf(START, ABORT), watch.sent)
    }
}
