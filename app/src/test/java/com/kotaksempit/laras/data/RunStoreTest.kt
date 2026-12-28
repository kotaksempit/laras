package com.kotaksempit.laras.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.kotaksempit.laras.protocol.parseLaps
import com.kotaksempit.laras.protocol.parseRunBlock
import com.kotaksempit.laras.protocol.parseRunHeader
import com.kotaksempit.laras.protocol.parseSamples
import com.kotaksempit.laras.protocol.recorded
import com.kotaksempit.laras.sync.RawRun
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.time.ZoneId

/** A recorded run as the reader delivers it. */
fun recordedRun(name: String): RawRun {
    val blocks = mapOf("header" to recorded("$name-header"), "log-0" to recorded("$name-log"), "laps-0" to recorded("$name-laps"))
    return RawRun(
        0, parseRunHeader(blocks.getValue("header")), parseSamples(parseRunBlock(blocks.getValue("log-0")).data),
        parseLaps(parseRunBlock(blocks.getValue("laps-0")).data), true, blocks,
    )
}

/** A point [metres] north of a place in the sea, [t] seconds after the epoch. */
fun point(t: Long, metres: Double, acc: Float = 5f) = Point(t * 1000, metres / 111_195.0, 0.0, acc)

class RunStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val dir get() = File(tmp.root, "runs")
    private val run1 = recordedRun("run1")
    private val run2 = recordedRun("run2")
    private val start1 = run1.header.start.epochSecond
    private val start2 = run2.header.start.epochSecond

    private var prefs: androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>? = null

    /** Opens the folder afresh, as after a restart. */
    private fun TestScope.store(): RunStore {
        val ds = prefs ?: PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "runs.preferences_pb") }.also { prefs = it }
        return RunStore(dir, ds)
    }

    private suspend fun RunStore.all() = also { load() }.runs.value!!

    @Test fun savedRunSurvivesReopening() = runTest {
        store().save(run2)
        val run = store().all().single()
        assertEquals(start2, run.start)
        assertEquals(203, run.end - run.start)
        assertEquals(180, run.durationS)
        assertEquals(0.1086, run.km!!, 0.0001)
        assertEquals(27 * 60 + 37, run.paceS)
        assertEquals(4, run.kcal)
        assertEquals(84, run.cadence)
        assertEquals(89, run.samples.size)
        assertEquals(Sample(78, 13 * 60 + 56, 0x60), run.samples[38])
        assertEquals(1, run.laps.size)
        assertTrue(run.complete)
    }

    @Test fun newestFirst() = runTest {
        val store = store()
        store.save(run2); store.save(run1)
        assertEquals(listOf(start2, start1), store.all().map { it.start })
    }

    @Test fun savedOnce() = runTest {
        val store = store()
        store.save(run2); store.setWalk(start2, false); store.save(run2)
        assertEquals(1, store.all().size)
        assertFalse(store.all().single().walk) // what the owner changed stays
        assertTrue(store.has(run2.header.start))
        assertFalse(store.has(run1.header.start))
    }

    @Test fun rawBlocksAreKept() = runTest {
        store().save(run2)
        val blocks = store().blocks(start2)
        assertEquals(setOf("header", "log-0", "laps-0"), blocks.keys)
        assertArrayEquals(recorded("run2-log"), blocks["log-0"])
    }

    @Test fun deletedStaysDeleted() = runTest {
        val store = store()
        store.save(run2)
        store.openPath(start2 + 1).apply { append(point(start2, 0.0)); close() }
        store.delete(start2)
        assertEquals(emptyList<Run>(), store.all())
        assertTrue(store().has(run2.header.start)) // the watch still has it
        store().save(run2)
        assertEquals(emptyList<Run>(), store().all())
        assertEquals(listOf("$start2.deleted"), dir.list()!!.toList())
    }

    @Test fun damagedFileIsSkippedNotDeleted() = runTest {
        store().save(run1)
        File(dir, "$start2.json").writeText("{ not json")
        assertEquals(listOf(start1), store().all().map { it.start })
        assertTrue(File(dir, "$start2.json").exists())
        assertFalse(store().has(run2.header.start)) // so it is read again
    }

    @Test fun leftoverOfAnInterruptedSaveIsIgnored() = runTest {
        dir.mkdirs()
        File(dir, "$start2.json.tmp").writeText("{")
        assertEquals(emptyList<Run>(), store().all())
    }

    @Test fun walkAtNineMinutes() = runTest {
        assertTrue(isWalk(null))
        assertTrue(isWalk(541))
        assertFalse(isWalk(540))
        store().save(run2)
        assertTrue(store().all().single().walk)
    }

    @Test fun changingWalkRaisesVersion() = runTest {
        val store = store()
        store.save(run2)
        store.markSent(start2, 1)
        store.setWalk(start2, true) // no change
        assertEquals(1, store.all().single().version)
        store.setWalk(start2, false)
        val run = store().all().single()
        assertEquals(2, run.version)
        assertEquals(1, run.sentVersion)
    }

    @Test fun pathJoinsWithin60s() = runTest {
        val store = store()
        store.save(run2)
        val run = store.all().single()
        store.openPath(start2 + 61).apply { append(point(start2, 0.0)); close() }
        assertNull(store.path(run))
        store.openPath(start2 - 60).apply { append(point(start2, 7.0)); close() }
        assertEquals(start2 - 60, store.path(run)!!.start)
    }

    @Test fun pathKeepsEveryPointAndPauses() = runTest {
        val store = store()
        val points = listOf(point(1, 0.0), point(2, 3.0, acc = 80f), point(9, 5.0))
        store.openPath(100).apply { append(points[0]); append(points[1]); close() }
        store.openPath(100).apply { pause(); pause(); append(points[2]); close() } // goes on after a restart
        assertEquals(listOf(points.take(2), points.drop(2)), store.pathAt(100)!!.parts)
    }

    @Test fun cutOffLastLineIsIgnored() = runTest {
        val store = store()
        store.openPath(100).apply { append(point(1, 0.0)); close() }
        File(dir, "path-100.jsonl").appendText("{\"t\":20")
        assertEquals(1, store.pathAt(100)!!.parts.single().size)
        store.openPath(100).apply { append(point(3, 0.0)); close() }
        assertEquals(2, store.pathAt(100)!!.parts.single().size) // and does not spoil the next one
    }

    @Test fun pathWithoutRunIsKept() = runTest {
        store().openPath(100).apply { append(point(1, 0.0)); close() }
        store().load()
        assertTrue(File(dir, "path-100.jsonl").exists())
    }

    private fun RunStore.recordPath(start: Long) = openPath(start).apply { append(point(start, 0.0)); close() }

    /** Its run was deleted on the watch, or never saved there. */
    @Test fun oldPathWithoutARunIsDropped() = runTest {
        val store = store()
        store.save(run1)
        listOf(start1 + 30, start1 + 1_000, start1 + 90_000).forEach { store.recordPath(it) }
        store.dropPathsWithoutRun(before = start1 + 50_000)
        assertEquals(setOf("path-${start1 + 30}.jsonl", "path-${start1 + 90_000}.jsonl"), dir.list()!!.filter { it.startsWith("path-") }.toSet())
    }

    /** The watch says "start" again after a lost connection, and the path goes on in another file. */
    @Test fun secondHalfOfAPathIsKept() = runTest {
        val store = store()
        store.save(run2)
        store.recordPath(start2)
        store.recordPath(start2 + 100) // the run took 203 s
        store.dropPathsWithoutRun(before = start2 + 50_000)
        assertEquals(2, dir.list()!!.count { it.startsWith("path-") })
    }

    @Test fun pathOfARunThatCannotBeReadIsKept() = runTest {
        store().recordPath(1_000)
        File(dir, "1000.json").writeText("{ broken")
        store().dropPathsWithoutRun(before = 5_000)
        assertTrue(File(dir, "path-1000.jsonl").exists())
    }

    @Test fun runKnowsTheTimeZoneItWasIn() = runTest {
        var zone = ZoneId.of("Asia/Tokyo")
        store() // makes prefs
        val store = RunStore(dir, prefs!!) { zone }
        store.save(run1)
        zone = ZoneId.of("Asia/Kuala_Lumpur")
        assertEquals(9 * 3600, store.all().single().offsetS)
    }

    @Test fun switchesStartOff() = runTest {
        val store = store()
        assertFalse(store.recordPath.first())
        assertFalse(store.health.first())
        store.setRecordPath(true); store.setHealth(true)
        assertTrue(store.recordPath.first() && store.health.first())
    }

    @Test fun distanceIgnoresJitterPoorPointsAndPauses() {
        val path = Path(
            0,
            listOf(
                listOf(point(1, 0.0), point(2, 3.0), point(3, 0.0), point(4, 500.0, acc = 31f), point(5, 20.0)),
                listOf(point(60, 300.0), point(61, 310.0)), // moved on during a pause
            ),
        )
        assertEquals(30.0, pathMetres(path), 0.1)
    }

    /** The first seconds of a path recorded while sitting still (2026-12-24), as distances from its start. */
    @Test fun findingItsPlaceIsNotWalking() {
        val c = DistanceCounter()
        listOf(0 to 0.2f, 1 to 0.8f, 8 to 0f, 37 to 0f, 32 to 0f, 25 to 0f, 22 to 0f, 19 to 0f, 18 to 0f, 16 to 0f)
            .forEachIndexed { i, (metres, speed) -> c.add(point(i.toLong(), metres.toDouble(), acc = 8f).copy(speed = speed)) }
        assertEquals(0.0, c.metres, 0.1)
        // Walking away from there counts, give or take the 5 m that are taken for jitter at each end.
        (1..40).forEach { c.add(point(9L + it, 16 + it * 1.4, acc = 5f).copy(speed = 1.4f)) }
        assertEquals(56.0, c.metres, 10.0)
    }

    @Test fun jumpsNobodyCanRunDoNotCount() {
        val c = DistanceCounter()
        c.add(point(0, 0.0))
        c.add(point(1, 27.0)) // no speed known
        assertEquals(0.0, c.metres, 0.1)
        c.add(point(3, 37.0))
        assertEquals(10.0, c.metres, 0.1)
        c.add(point(33, 137.0)) // half a minute without reception
        assertEquals(110.0, c.metres, 0.1)
    }

    @Test fun phoneDistanceOnlyWhenWatchHasUnderHalf() = runTest {
        store().save(run2)
        val run = store().all().single().copy(km = 0.5)
        fun path(m: Double) = Path(0, listOf(listOf(point(1, 0.0), point(601, m))))
        assertEquals(ShownDistance(0.5, byPhone = false), shownDistance(run, null))
        assertEquals(ShownDistance(0.5, byPhone = false), shownDistance(run, path(990.0)))
        assertEquals(1.1, shownDistance(run, path(1100.0))!!.km, 0.001)
        assertTrue(shownDistance(run.copy(km = null), path(20.0))!!.byPhone)
        assertNull(shownDistance(run.copy(km = null), path(0.0)))
        assertNull(shownDistance(run.copy(km = null), null))
    }

    /** Recorded from 60 to 120 s and from 600 to 640 s, paused in between. */
    private val paused = Run(
        start = 1000, end = 1700, durationS = 100, km = 0.1,
        samples = ((60..120 step 2) + (600..640 step 2)).map { Sample(it, null, 100) },
    )

    /** Walks at 1 m/s, but is driven at 10 m/s from 130 to 590 s. */
    private val driven = Path(
        1000,
        listOf((0L..700L step 5).map { t -> point(1000 + t, t + 9.0 * (t.coerceIn(130, 590) - 130)) }),
    )

    @Test fun whatThePhoneMeasuredDuringPausesDoesNotCount() {
        val path = driven.whileRecorded(paused)
        assertEquals(1000, path.start)
        assertEquals(listOf(60L to 120L, 600L to 640L), path.parts.map { p -> p.first().t / 1000 - 1000 to p.last().t / 1000 - 1000 })
        assertEquals(100.0, pathMetres(path), 1.0)
        assertEquals(ShownDistance(0.1, byPhone = false), shownDistance(paused, path))
    }

    @Test fun pausesThePhoneKnewOfStay() {
        val split = Path(1000, driven.parts.single().let { p -> listOf(p.filter { it.t < 1_090_000 }, p.filter { it.t >= 1_090_000 }) })
        assertEquals(3, split.whileRecorded(paused).parts.size)
    }

    @Test fun logThatDoesNotFitTheDurationIsNotTrusted() { // damaged, or not understood
        for (run in listOf(paused.copy(durationS = 700), paused.copy(samples = emptyList()))) {
            assertEquals(driven.parts, driven.whileRecorded(run).parts)
        }
    }

    @Test fun storedPathKeepsEverythingButIsGivenWithoutPauses() = runTest {
        val store = store()
        store.save(run2) // paused for 20 s
        val run = store.all().single()
        val writer = store.openPath(start2)
        (0L..203L).forEach { writer.append(point(start2 + it, it.toDouble())) }
        writer.close()
        assertEquals(204, store.pathAt(start2)!!.parts.single().size)
        assertEquals(2, store.path(run)!!.parts.size)
    }
}
