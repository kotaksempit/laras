package com.kotaksempit.laras.health

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.core.DataStore
import com.kotaksempit.laras.data.WatchId
import com.kotaksempit.laras.GBX2
import com.kotaksempit.laras.GBX
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.health.connect.client.records.ExerciseSessionRecord
import com.kotaksempit.laras.data.Path
import com.kotaksempit.laras.data.Run
import com.kotaksempit.laras.data.RunStore
import com.kotaksempit.laras.data.point
import com.kotaksempit.laras.data.recordedRun
import com.kotaksempit.laras.data.storeJson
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
import java.time.ZoneOffset

class RunExporterTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakeSink : RunSink {
        var allow = true
        var failAt: Long? = null
        val written = mutableListOf<Pair<Run, Path?>>()
        override suspend fun allowed() = allow
        val from = mutableListOf<WatchId>()
        override suspend fun write(id: WatchId, run: Run, path: Path?) {
            if (run.start == failAt) throw IOException("no")
            from += id
            written += run to path
        }
    }

    private val sink = FakeSink()
    private val notes = mutableListOf<String>()
    private val run2 = recordedRun("run2").header.start.epochSecond
    private val now = Instant.parse("2026-12-24T00:00:00Z")

    private suspend fun TestScope.store(on: Boolean = true, vararg more: Run): RunStore {
        val dir = File(tmp.root, "runs").also { it.mkdirs() }
        more.forEach { File(dir, "${it.start}.json").writeText(storeJson.encodeToString(it)) }
        prefs = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "runs.preferences_pb") }
        return RunStore(dir, prefs).also { it.save(recordedRun("run2")); it.setHealth(on) }
    }

    private lateinit var prefs: DataStore<Preferences>
    private fun exporter(store: RunStore) = RunExporter({ mapOf(GBX to store) }, sink, Clock.fixed(now, ZoneOffset.UTC)) { notes += it }
    private fun daysAgo(n: Long) = now.epochSecond - n * 86_400

    @Test fun sendsLast30DaysOldestFirst() = runTest {
        val store = store(true, Run(daysAgo(31), daysAgo(31) + 60, 60), Run(daysAgo(29), daysAgo(29) + 60, 60))
        exporter(store).push()
        assertEquals(listOf(daysAgo(29), run2), sink.written.map { it.first.start })
    }

    @Test fun sendsOnce() = runTest {
        val e = exporter(store())
        e.push(); e.push()
        assertEquals(1, sink.written.size)
    }

    @Test fun changedWalkIsSentAgain() = runTest {
        val store = store()
        val e = exporter(store)
        e.push()
        store.setWalk(run2, false)
        e.push()
        assertEquals(listOf(1 to true, 2 to false), sink.written.map { it.first.version to it.first.walk })
    }

    @Test fun pathGoesAlong() = runTest {
        val store = store()
        store.openPath(run2 + 2).apply { append(point(run2 + 2, 0.0)); close() }
        exporter(store).push()
        assertEquals(1, sink.written.single().second!!.parts.single().size)
    }

    @Test fun offSendsNothing() = runTest {
        exporter(store(on = false)).push()
        assertTrue(sink.written.isEmpty())
    }

    @Test fun withdrawnPermissionTurnsOff() = runTest {
        sink.allow = false
        val store = store()
        exporter(store).push()
        assertFalse(store.health.first())
        assertTrue(sink.written.isEmpty())
    }

    @Test fun failureKeepsUnsent() = runTest {
        val store = store(true, Run(daysAgo(5), daysAgo(5) + 60, 60))
        sink.failAt = run2
        val e = exporter(store)
        e.push()
        assertEquals(listOf(daysAgo(5)), sink.written.map { it.first.start })
        sink.failAt = null
        e.push()
        assertEquals(listOf(daysAgo(5), run2), sink.written.map { it.first.start })
    }

    @Test fun refusedRunDoesNotBlockNewerOnes() = runTest {
        val store = store(true, Run(daysAgo(5), daysAgo(5) + 60, 60))
        sink.failAt = daysAgo(5)
        exporter(store).push()
        assertEquals(listOf(run2), sink.written.map { it.first.start })
    }

    @Test fun routeInsideSession() {
        val run = Run(start = 100, end = 200, durationS = 100)
        val path = Path(
            99,
            listOf(
                listOf(point(99, 0.0), point(100, 1.0), point(101, 2.0), point(101, 3.0), point(102, 4.0, acc = 90f)),
                listOf(point(100, 5.0), point(199, 6.0), point(200, 7.0)), // the clock went back
            ),
        )
        assertEquals(listOf(100L, 101L, 199L), routePoints(run, path).map { it.t / 1000 })
    }

    /** Samsung Health makes a workout of its own out of every part marked inside a session, pauses included. */
    @Test fun pauseIsNotMarked() = runTest {
        val store = store()
        store.load()
        val session = runRecords(GBX, store.runs.value!!.single(), null, false, ZoneOffset.UTC.rules)
            .filterIsInstance<ExerciseSessionRecord>().single()
        assertTrue(session.segments.isEmpty())
        assertEquals(203, session.endTime.epochSecond - session.startTime.epochSecond)
    }

    @Test fun runsSentInAnOlderFormAreReplaced() = runTest {
        val store = store()
        store.markSent(run2, 1) // as before the pause was left out
        val e = exporter(store)
        e.push(); e.push()
        val sent = sink.written.single().first
        assertTrue(runRecords(GBX, sent, null, false, ZoneOffset.UTC.rules).all { it.metadata.clientRecordVersion > 1 })
    }

    /** It may be sent from another country. */
    @Test fun runKeepsItsTimeZone() = runTest {
        val run = store().runs.value!!.first()
        fun offsets(r: com.kotaksempit.laras.data.Run) =
            runRecords(GBX, r, null, false, ZoneOffset.ofHours(9).rules).filterIsInstance<ExerciseSessionRecord>().single().let { listOf(it.startZoneOffset, it.endZoneOffset) }
        assertEquals(List(2) { ZoneOffset.ofHours(8) }, offsets(run.copy(offsetS = 8 * 3600)))
        assertEquals(List(2) { ZoneOffset.ofHours(9) }, offsets(run.copy(offsetS = null)))
    }

    @Test fun runsOfAllWatchesGoOut() = runTest {
        val first = store()
        val dir = File(tmp.root, "runs-GBX_100-2").also { it.mkdirs() }
        File(dir, "${daysAgo(3)}.json").writeText(storeJson.encodeToString(Run(daysAgo(3), daysAgo(3) + 60, 60)))
        val second = RunStore(dir, prefs)
        val e = RunExporter({ mapOf(GBX to first, GBX2 to second) }, sink, Clock.fixed(now, ZoneOffset.UTC)) { notes += it }
        e.push(); e.push()
        assertEquals(mapOf(GBX to run2, GBX2 to daysAgo(3)), sink.from.zip(sink.written.map { it.first.start }).toMap())
        assertEquals(2, sink.written.size)
        assertTrue("one switch for all", second.health.first())
    }

    /** Otherwise Health Connect would have them twice, or one would replace another. */
    @Test fun recordIdsOfTheFirstWatchStay() {
        val run = Run(start = 100, end = 200, durationS = 100, km = 1.0, kcal = 5)
        fun ids(id: WatchId) = runRecords(id, run, null, false, ZoneOffset.UTC.rules).map { it.metadata.clientRecordId }
        assertEquals(listOf("run-100", "run-100-km", "run-100-kcal"), ids(GBX))
        assertEquals(listOf("run-GBX_100-2-100", "run-GBX_100-2-100-km", "run-GBX_100-2-100-kcal"), ids(GBX2))
    }
}
