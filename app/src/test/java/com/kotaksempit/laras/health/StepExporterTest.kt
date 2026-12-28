package com.kotaksempit.laras.health

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.kotaksempit.laras.data.StepStore
import com.kotaksempit.laras.protocol.StepRecord
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class StepExporterTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakeSink : HealthSink {
        var allowed: () -> Boolean = { true }
        var failing = false
        val written = mutableListOf<Map<Long, Int>>()
        override suspend fun allowed() = allowed.invoke()
        override suspend fun write(hours: Map<Long, Int>) {
            if (failing) throw IOException("no service")
            written += hours
        }
    }

    private var now = Instant.parse("2026-12-22T11:41:00Z")
    private val clock = object : Clock() {
        override fun instant() = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId) = this
    }
    private val hour get() = now.epochSecond / 3600
    private val sink = FakeSink()
    private lateinit var store: StepStore
    private lateinit var second: StepStore
    private lateinit var exporter: StepExporter

    private suspend fun TestScope.setUp(on: Boolean = true) {
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "steps.preferences_pb") }
        store = StepStore(ds)
        second = StepStore(ds, "GBX_100-2/")
        store.setHealth(on)
        exporter = StepExporter({ listOf(store, second) }, sink, clock) {}
    }

    private suspend fun save(vararg hours: Pair<Long, Int>) = store.count(*hours)

    private suspend fun StepStore.count(vararg hours: Pair<Long, Int>) =
        save(StepRecord(now, null, null, mapOf(*hours), emptyMap()), now, ZoneOffset.UTC)

    @Test fun offSendsNothing() = runTest {
        setUp(on = false)
        save(hour - 1 to 100)
        exporter.push()
        assertEquals(emptyList<Any>(), sink.written)
    }

    @Test fun sendsCompletedHoursOnce() = runTest {
        setUp()
        save(hour - 1 to 100, hour - 2 to 50)
        exporter.push()
        exporter.push()
        assertEquals(listOf(mapOf(hour - 1 to 100, hour - 2 to 50)), sink.written)
    }

    @Test fun currentHourWaits() = runTest {
        setUp()
        val h = hour
        save(h to 30)
        exporter.push()
        assertEquals(emptyList<Any>(), sink.written)
        now = now.plusSeconds(3600)
        exporter.push()
        assertEquals(listOf(mapOf(h to 30)), sink.written)
    }

    @Test fun grownHourIsSentAgain() = runTest {
        setUp()
        save(hour - 1 to 100, hour - 2 to 50)
        exporter.push()
        save(hour - 1 to 120)
        exporter.push()
        assertEquals(mapOf(hour - 1 to 120), sink.written.last())
        assertEquals(2, sink.written.size)
    }

    @Test fun failureKeepsHoursUnsent() = runTest {
        setUp()
        save(hour - 1 to 100)
        sink.failing = true
        exporter.push()
        val data = store.data.first()
        assertTrue(data.health)
        assertEquals(emptyMap<Long, Int>(), data.sent)
        sink.failing = false
        exporter.push()
        assertEquals(listOf(mapOf(hour - 1 to 100)), sink.written)
    }

    @Test fun withdrawnPermissionTurnsOff() = runTest {
        setUp()
        save(hour - 1 to 100)
        sink.allowed = { throw IOException("no service") }
        exporter.push()
        assertTrue(store.data.first().health)
        sink.allowed = { false }
        exporter.push()
        val data = store.data.first()
        assertFalse(data.health)
        assertEquals(emptyMap<Long, Int>(), data.sent)
        assertEquals(emptyList<Any>(), sink.written)
    }

    @Test fun olderThanThirtyDaysStays() = runTest {
        setUp()
        val month = 30 * 24
        save(hour - month to 5, hour - month - 1 to 6)
        exporter.push()
        assertEquals(listOf(mapOf(hour - month to 5)), sink.written)
    }

    @Test fun highestCountGoesOut() = runTest {
        setUp()
        store.count(hour - 1 to 100, hour - 2 to 50)
        second.count(hour - 1 to 40, hour - 2 to 60, hour - 3 to 7)
        exporter.push()
        exporter.push()
        assertEquals(listOf(mapOf(hour - 1 to 100, hour - 2 to 60, hour - 3 to 7)), sink.written)
    }

    @Test fun lowerCountOfTheOtherIsNotSent() = runTest {
        setUp()
        store.count(hour - 1 to 100)
        exporter.push()
        second.count(hour - 1 to 80)
        exporter.push()
        assertEquals(1, sink.written.size)
        second.count(hour - 1 to 120)
        exporter.push()
        assertEquals(mapOf(hour - 1 to 120), sink.written.last())
    }

    @Test fun notAgainAfterADayWasDeletedOnTheOther() = runTest {
        setUp()
        store.count(hour - 1 to 100)
        second.count(hour - 1 to 80)
        exporter.push()
        store.delete(now.atZone(ZoneOffset.UTC).toLocalDate(), ZoneOffset.UTC)
        repeat(3) { exporter.push() }
        assertTrue("${sink.written}", sink.written.size <= 2)
    }

    @Test fun switchIsForAll() = runTest {
        setUp(on = false)
        second.count(hour - 1 to 80)
        exporter.push()
        assertEquals(emptyList<Any>(), sink.written)
        second.setHealth(true)
        assertTrue(store.data.first().health)
        exporter.push()
        assertEquals(1, sink.written.size)
    }
}
