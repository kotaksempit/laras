package com.kotaksempit.laras.sync

import com.kotaksempit.laras.data.PathLog
import com.kotaksempit.laras.data.Point
import com.kotaksempit.laras.data.point
import com.kotaksempit.laras.protocol.RunCommand
import com.kotaksempit.laras.toHex
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE

@OptIn(ExperimentalCoroutinesApi::class)
class RunTrackerTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakePositions : Positions {
        var works = true
        var delayMs = 0L
        var running = false
        var starts = 0
        var onPoint: (Point) -> Unit = {}
        override suspend fun start(onPoint: (Point) -> Unit): Boolean {
            starts++
            this.onPoint = onPoint
            delay(delayMs)
            running = works
            return works
        }
        override fun stop() { running = false }
    }

    private val positions = FakePositions()
    private var allowed = true
    private val sent = mutableListOf<String>()
    private var linkUp = true
    private val notes = mutableListOf<String>()
    /** What was written per path: points as metres, and pauses. */
    private val paths = mutableMapOf<Long, MutableList<String>>()
    private val send: suspend (ByteArray) -> Unit = {
        if (!linkUp) throw IOException("dropped")
        sent += when (it[1].toInt()) {
            3 -> "ready"
            4 -> "no location"
            5 -> "+${(it[7].toInt() and 0xFF) or ((it[8].toInt() and 0xFF) shl 8)}"
            else -> it.toHex()
        }
    }

    private fun TestScope.tracker(positions: Positions = this@RunTrackerTest.positions, state: String = "current.json") = RunTracker(
        backgroundScope, { currentTime }, positions, { allowed },
        { start ->
            val lines = paths.getOrPut(start) { mutableListOf() }
            object : PathLog {
                override fun append(p: Point) { lines += "%.0f".format(p.lat * 111_195) }
                override fun pause() { lines += "pause" }
                override fun close() { lines += "close" }
            }
        },
        File(tmp.root, state), { notes += it },
    )

    private fun TestScope.at(metres: Double, acc: Float = 5f) = positions.onPoint(point(0, metres, acc).copy(t = currentTime))

    /** Walks from [from] for [seconds] at 1.5 m/s, with a position every second. */
    private fun TestScope.walk(from: Double, seconds: Int) = repeat(seconds) {
        at(from + 1.5 * it)
        advanceTimeBy(1_000)
        runCurrent()
    }

    private fun metresSent() = sent.filter { it.startsWith("+") }.sumOf { it.drop(1).toInt() }

    @Test fun readyThenDistance() = runTest {
        val t = tracker()
        t.command(RunCommand.Start, send)
        assertTrue(t.underWay.value)
        walk(0.0, 60)
        t.command(RunCommand.Stop, send)
        assertEquals("ready", sent.first())
        assertTrue("${metresSent()}", metresSent() in 78..90)
        assertTrue(sent.size in 10..13)
        assertFalse(t.underWay.value || positions.running)
        assertEquals("close", paths.getValue(0).last())
    }

    @Test fun switchedOffMeansNoLocation() = runTest {
        allowed = false
        val t = tracker()
        t.command(RunCommand.Start, send)
        assertEquals(listOf("no location"), sent)
        assertEquals(0, positions.starts)
        assertTrue(t.underWay.value)
        assertTrue(paths.isEmpty())
    }

    @Test fun refusedMeansNoLocation() = runTest {
        positions.works = false
        tracker().command(RunCommand.Start, send)
        assertEquals(listOf("no location"), sent)
    }

    @Test fun slowStartMeansNoLocation() = runTest {
        positions.delayMs = 10_000
        tracker().command(RunCommand.Start, send)
        assertEquals(3_000, currentTime)
        assertEquals(listOf("no location"), sent)
        assertFalse(positions.running)
    }

    @Test fun standingStillSendsNothing() = runTest {
        tracker().command(RunCommand.Start, send)
        repeat(30) { at(if (it % 2 == 0) 0.0 else 4.0); advanceTimeBy(1_000) }
        assertEquals(listOf("ready"), sent)
    }

    @Test fun poorAccuracyIsKeptButNotCounted() = runTest {
        tracker().command(RunCommand.Start, send)
        at(0.0); at(400.0, acc = 60f)
        advanceTimeBy(6_000)
        assertEquals(listOf("ready"), sent)
        assertEquals(listOf("0", "400"), paths.getValue(0))
    }

    @Test fun pauseIsNotCounted() = runTest {
        val t = tracker()
        t.command(RunCommand.Start, send)
        at(0.0); at(10.1)
        t.command(RunCommand.Pause, send)
        at(200.0)
        advanceTimeBy(3 * MINUTE)
        t.command(RunCommand.Resume, send)
        at(300.0); at(310.1)
        advanceTimeBy(5_001)
        assertEquals(20, metresSent())
        assertEquals(2, sent.count { it == "ready" })
        assertFalse("no location" in sent)
        assertEquals(listOf("0", "10", "pause", "300", "310"), paths.getValue(0))
    }

    @Test fun fractionsAreCarriedOver() = runTest {
        tracker().command(RunCommand.Start, send)
        at(0.0)
        repeat(4) { at(5.6 * (it + 1)); advanceTimeBy(5_001); runCurrent() }
        assertEquals(listOf("+5", "+6", "+5", "+6"), sent.drop(1))
    }

    @Test fun failedSendIsNotLost() = runTest {
        tracker().command(RunCommand.Start, send)
        linkUp = false
        at(0.0); advanceTimeBy(10_000); at(50.1)
        advanceTimeBy(20_000)
        assertEquals(listOf("ready"), sent)
        linkUp = true
        advanceTimeBy(5_000); runCurrent()
        assertEquals(listOf("ready", "+50"), sent)
    }

    @Test fun minuteWithoutPositionGivesUp() = runTest {
        val t = tracker()
        t.command(RunCommand.Start, send)
        walk(0.0, 10)
        advanceTimeBy(70_000)
        assertEquals("no location", sent.last())
        val before = sent.size
        walk(500.0, 30)
        assertEquals(before, sent.size) // the watch measures now
        assertTrue("500" in paths.getValue(0)) // but the path goes on
        // The next question gets a fresh answer, without what the watch has measured meanwhile.
        t.command(RunCommand.Pause, send); t.command(RunCommand.Resume, send)
        assertEquals("ready", sent.last())
        advanceTimeBy(5_001)
        assertEquals("ready", sent.last())
    }

    @Test fun resumeIndoorsStaysWithTheWatch() = runTest {
        val t = tracker()
        t.command(RunCommand.Start, send)
        advanceTimeBy(70_000)
        t.command(RunCommand.Pause, send); t.command(RunCommand.Resume, send)
        assertEquals("no location", sent.last())
    }

    @Test fun longPauseIsFollowedAgain() = runTest {
        val t = tracker()
        t.command(RunCommand.Start, send)
        t.command(RunCommand.Pause, send)
        repeat(40) { at(0.0); advanceTimeBy(MINUTE / 2) }
        assertFalse(positions.running)
        t.command(RunCommand.Resume, send)
        assertTrue(positions.running)
        assertEquals("ready", sent.last())
        assertEquals(setOf(0L), paths.keys)
    }

    @Test fun stopsWhenStill() = runTest {
        val t = tracker()
        t.command(RunCommand.Start, send)
        repeat(14) { at(it * 3.0); advanceTimeBy(MINUTE / 2); at(it * 3.0); advanceTimeBy(MINUTE / 2) }
        assertTrue(positions.running)
        repeat(4) { at(40.0); advanceTimeBy(MINUTE / 2) }
        assertFalse(positions.running)
        assertEquals("no location", sent.last())
        assertTrue(t.underWay.value) // as far as we know the watch still counts
    }

    @Test fun walkingOnKeepsItGoing() = runTest {
        tracker().command(RunCommand.Start, send)
        repeat(60) { at(it * 60.0); advanceTimeBy(MINUTE / 2) }
        assertTrue(positions.running)
    }

    @Test fun stopsAfterHalfAnHourWithoutPositions() = runTest {
        tracker().command(RunCommand.Start, send)
        advanceTimeBy(29 * MINUTE)
        assertTrue(positions.running)
        advanceTimeBy(2 * MINUTE)
        assertFalse(positions.running)
        assertEquals(listOf("ready", "no location"), sent)
    }

    @Test fun stopsAfter12Hours() = runTest {
        val t = tracker().also { it.connected() }
        t.command(RunCommand.Start, send)
        repeat(12 * 60 - 1) { at(it * 60.0); advanceTimeBy(MINUTE) }
        assertTrue(t.underWay.value && positions.running)
        repeat(3) { at(-it * 60.0); advanceTimeBy(MINUTE) }
        assertFalse(t.underWay.value || positions.running)
    }

    @Test fun runWithoutLocationAlsoEndsAfter12Hours() = runTest {
        allowed = false
        val t = tracker()
        t.command(RunCommand.Start, send)
        advanceTimeBy(12 * HOUR + MINUTE)
        assertFalse(t.underWay.value)
    }

    @Test fun answerAboutAnOldRunDoesNotEndANewOne() = runTest {
        allowed = false
        val t = tracker()
        t.command(RunCommand.Start) { }
        val asked = t.running
        advanceTimeBy(300_000)
        t.command(RunCommand.Start) { }
        t.notRecording(asked)
        assertTrue(t.underWay.value)
        t.notRecording(null) // asked when none was under way
        assertTrue(t.underWay.value)
        t.notRecording(t.running)
        assertFalse(t.underWay.value)
    }

    @Test fun savedEndsARunTheWatchMeasures() = runTest {
        allowed = false
        val t = tracker()
        t.command(RunCommand.Start, send)
        t.maybeSaved()
        assertFalse(t.underWay.value)
    }

    @Test fun savedDoesNotEndARunThePhoneMeasures() = runTest {
        val t = tracker()
        t.command(RunCommand.Start, send)
        t.maybeSaved() // may only be about the battery
        assertTrue(t.underWay.value && positions.running)
    }

    @Test fun savedEndsARunLeftToTheWatch() = runTest {
        val t = tracker()
        t.command(RunCommand.Start, send)
        advanceTimeBy(70_000)
        t.maybeSaved()
        assertFalse(t.underWay.value || positions.running)
    }

    /** Walks on for [minutes], with a position a minute. */
    private fun TestScope.walkOn(minutes: Int) = repeat(minutes) {
        at((currentTime / MINUTE) * 60.0)
        advanceTimeBy(MINUTE)
    }

    @Test fun gpsStopsAnHourAfterTheWatchIsGone() = runTest {
        val t = tracker().also { it.connected() }
        t.command(RunCommand.Start, send)
        walkOn(10)
        t.disconnected()
        walkOn(50)
        assertTrue(positions.running)
        walkOn(12)
        assertFalse(positions.running)
    }

    @Test fun watchThatComesBackIsFollowedOn() = runTest {
        val t = tracker().also { it.connected() }
        t.command(RunCommand.Start, send)
        repeat(4) {
            t.disconnected()
            walkOn(30)
            t.connected()
        }
        assertTrue(positions.running)
    }

    /** Its end may have come while we could not hear it. */
    @Test fun runMayBeOverAfterADroppedConnection() = runTest {
        val t = tracker().also { it.connected() }
        t.command(RunCommand.Start, send)
        walkOn(5)
        assertFalse(t.mayBeOver(3 * MINUTE))
        t.notRecording(t.running)
        assertTrue("no doubt", t.underWay.value)
        t.disconnected()
        t.connected()
        assertTrue(t.mayBeOver(3 * MINUTE))
        t.notRecording(t.running)
        assertFalse(t.underWay.value || positions.running)
    }

    /** Heard while the connection was being set up, which then failed: we were never connected. */
    @Test fun startOnAConnectionThatDoesNotComeAboutKeepsTheLimits() = runTest {
        val t = tracker()
        t.disconnected()
        t.command(RunCommand.Start, send)
        walkOn(55)
        assertTrue(positions.running)
        t.connected()
        assertTrue(t.mayBeOver(3 * MINUTE))
        t.disconnected()
        walkOn(30)
        t.command(RunCommand.Resume, send)
        walkOn(62)
        assertFalse(positions.running)
    }

    @Test fun stoppedByTheOwner() = runTest {
        val t = tracker()
        t.command(RunCommand.Start, send)
        t.stopFollowing()
        assertFalse(positions.running)
        assertEquals("no location", sent.last())
        assertTrue(t.underWay.value)
    }

    @Test fun resumeDoesNotUndoTheOwnersStop() = runTest {
        val t = tracker()
        t.command(RunCommand.Start, send)
        t.stopFollowing()
        t.command(RunCommand.Pause, send); t.command(RunCommand.Resume, send)
        assertFalse(positions.running)
        assertEquals("no location", sent.last())
        val later = tracker()
        later.restore(send)
        later.command(RunCommand.Resume, send)
        assertFalse(positions.running)
        later.command(RunCommand.Start, send) // the next run is another matter
        assertTrue(positions.running)
    }

    @Test fun pathFollowedAgainStartsANewPart() = runTest {
        val t = tracker()
        t.command(RunCommand.Start, send)
        repeat(32) { at(0.0); advanceTimeBy(MINUTE / 2) }
        assertFalse(positions.running)
        t.command(RunCommand.Pause, send); t.command(RunCommand.Resume, send)
        assertEquals(listOf("close", "pause"), paths.getValue(0).takeLast(2))
    }

    @Test fun gpsStopsEvenIfTheWatchCannotBeTold() = runTest {
        val t = tracker()
        var runningWhenTold = true
        t.command(RunCommand.Start) { runningWhenTold = positions.running }
        t.stopFollowing()
        assertFalse(runningWhenTold)
    }

    @Test fun restartDuringAPauseStaysPaused() = runTest {
        val first = tracker()
        first.command(RunCommand.Start, send)
        first.command(RunCommand.Pause, send)
        val t = tracker()
        t.restore(send)
        at(0.0); at(50.0)
        advanceTimeBy(5_001)
        assertEquals(0, metresSent())
    }

    @Test fun restartRemembersThatTheWatchMeasures() = runTest {
        tracker().command(RunCommand.Start, send)
        advanceTimeBy(70_000)
        assertEquals("no location", sent.last())
        val t = tracker()
        t.restore(send)
        at(0.0); at(50.0)
        advanceTimeBy(5_001)
        assertEquals(0, metresSent())
    }

    @Test fun fullDiskOnPauseIsNoError() = runTest {
        val broken = object : PathLog {
            override fun append(p: Point) = throw IOException("disk full")
            override fun pause() = throw IOException("disk full")
            override fun close() = throw IOException("disk full")
        }
        val t = RunTracker(backgroundScope, { currentTime }, positions, { true }, { broken }, File(tmp.root, "current.json"), {})
        t.command(RunCommand.Start, send)
        at(0.0); at(50.1)
        t.command(RunCommand.Pause, send); t.command(RunCommand.Resume, send); t.command(RunCommand.Stop, send)
        assertFalse(t.underWay.value)
    }

    @Test fun startTwiceBeginsAfresh() = runTest {
        val t = tracker()
        t.command(RunCommand.Start, send)
        advanceTimeBy(10_000)
        t.command(RunCommand.Start, send)
        assertEquals(setOf(0L, 10L), paths.keys)
        assertEquals(listOf("close"), paths.getValue(0))
        assertTrue(positions.running)
    }

    @Test fun resumeWithoutStartIsAnswered() = runTest {
        tracker().command(RunCommand.Resume, send)
        assertEquals(listOf("ready"), sent)
    }

    @Test fun answerThatCannotBeSentIsNoError() = runTest {
        linkUp = false
        val t = tracker()
        t.command(RunCommand.Start, send)
        assertTrue(t.underWay.value)
        at(0.0); advanceTimeBy(4_000); at(20.1)
        advanceTimeBy(20_000)
        linkUp = true
        advanceTimeBy(5_000); runCurrent()
        assertEquals(listOf("ready", "+20"), sent) // in the order the watch needs
    }

    @Test fun noLocationIsRepeatedUntilItArrives() = runTest {
        allowed = false
        linkUp = false
        tracker().command(RunCommand.Start, send)
        advanceTimeBy(20_000)
        linkUp = true
        advanceTimeBy(20_000)
        assertEquals(listOf("no location"), sent)
    }

    @Test fun restoreTellsTheWatchOnceItIsBack() = runTest {
        File(tmp.root, "current.json").writeText("""{"startedMs":0,"following":true,"seenMs":0}""")
        allowed = false
        linkUp = false // nothing is connected right after a restart
        tracker().restore(send)
        advanceTimeBy(20_000)
        linkUp = true
        advanceTimeBy(20_000)
        assertEquals(listOf("no location"), sent)
    }

    @Test fun restoresAfterRestart() = runTest {
        tracker().command(RunCommand.Start, send)
        walk(0.0, 60)
        positions.running = false // the app was closed
        val t = tracker()
        t.restore(send)
        assertTrue(t.underWay.value && positions.running)
        assertEquals("pause", paths.getValue(0).last()) // a gap of unknown length
        walk(200.0, 10)
        assertEquals(setOf(0L), paths.keys)
    }

    @Test fun oldRunIsNotFollowedAgain() = runTest {
        tracker().command(RunCommand.Start, send)
        walk(0.0, 60)
        positions.running = false
        // The first tracker goes on in this test, but only the file matters to the next one.
        val file = File(tmp.root, "current.json").readText()
        advanceTimeBy(11 * MINUTE)
        File(tmp.root, "current.json").writeText(file)
        val t = tracker()
        t.restore(send)
        assertTrue(t.underWay.value)
        assertFalse(positions.running)
        advanceTimeBy(12 * HOUR)
        val later = tracker()
        later.restore(send)
        assertFalse(later.underWay.value)
    }

    @Test fun nothingToRestore() = runTest {
        val t = tracker()
        t.restore(send)
        File(tmp.root, "current.json").writeText("{ broken")
        t.restore(send)
        assertFalse(t.underWay.value)
    }

    @Test fun notesHoldNoPositions() = runTest {
        val t = tracker()
        t.command(RunCommand.Start, send)
        walk(3_336_000.0, 100) // 30 degrees north
        t.command(RunCommand.Stop, send)
        assertTrue(notes.isNotEmpty())
        assertFalse(notes.toString(), notes.any { "30.0" in it || "29.9" in it })
    }

    /** Two watches with a run each; what the second one is told is in [toSecond]. */
    private inner class Two(scope: TestScope) {
        private val shared = SharedPositions(positions)
        val first = scope.tracker(shared.forOneWatch())
        val second = scope.tracker(shared.forOneWatch(), "current-2.json")
        val toSecond = mutableListOf<Int>()
        private val sendSecond: suspend (ByteArray) -> Unit = { toSecond += it[1].toInt() }
        suspend fun first(c: RunCommand) = first.command(c, send)
        suspend fun second(c: RunCommand) = second.command(c, sendSecond)
    }

    private suspend fun TestScope.two() = Two(this).also { it.first.connected(); it.second.connected() }

    @Test fun secondRunIsToldThereIsNoLocation() = runTest {
        val two = two()
        two.first(RunCommand.Start)
        val path = positions.onPoint
        two.second(RunCommand.Start)
        assertEquals(listOf("ready"), sent)
        assertEquals(listOf(4), two.toSecond)
        assertTrue(two.second.underWay.value)
        assertEquals(listOf(true, false), listOf(two.first, two.second).map { it.isFollowing })
        assertTrue(positions.running)
        assertEquals("the first goes on as before", path, positions.onPoint)
    }

    @Test fun endOfOneRunLeavesTheOthersPathAlone() = runTest {
        val two = two()
        two.first(RunCommand.Start)
        two.second(RunCommand.Start)
        two.second(RunCommand.Stop)
        two.second.cancel()
        assertTrue(positions.running)
        two.second(RunCommand.Start)
        two.second.stopFollowing()
        assertTrue(positions.running)
        assertTrue(two.first.isFollowing)
    }

    @Test fun freeAgainAfterTheEnd() = runTest {
        val two = two()
        two.first(RunCommand.Start)
        two.first(RunCommand.Stop)
        assertFalse(positions.running)
        two.second(RunCommand.Start)
        assertEquals(listOf(3), two.toSecond)
        two.first(RunCommand.Start)
        assertEquals("no location", sent.last())
    }

    @Test fun resumeGetsThemWhenFree() = runTest {
        val two = two()
        two.first(RunCommand.Start)
        two.second(RunCommand.Start)
        two.second(RunCommand.Pause)
        two.first(RunCommand.Stop)
        two.second(RunCommand.Resume)
        assertEquals(listOf(4, 3), two.toSecond)
        assertTrue(two.second.isFollowing)
    }

    @Test fun onesThatDidNotStartAreFree() = runTest {
        val two = two()
        positions.works = false
        two.first(RunCommand.Start)
        positions.works = true
        two.second(RunCommand.Start)
        assertEquals(listOf(3), two.toSecond)
    }
}
