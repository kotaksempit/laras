package com.kotaksempit.laras.ui

import com.kotaksempit.laras.data.Run
import com.kotaksempit.laras.data.Sample
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunGraphTest {
    private val zone = ZoneId.of("Asia/Kuala_Lumpur")
    private val today = LocalDate.of(2026, 12, 24) // a Thursday

    private fun run(at: String, km: Double?, durationS: Int = 600, samples: List<Sample> = emptyList()): Run {
        val start = LocalDateTime.parse(at).atZone(zone).toEpochSecond()
        return Run(start = start, end = start + durationS, durationS = durationS, km = km, samples = samples)
    }

    private val byDistance = MonthGoal(byTime = false, tenths = 950, minutes = 600)
    private val byTime = MonthGoal(byTime = true, tenths = 950, minutes = 600)

    private fun totals(span: RunSpan, vararg runs: Run, miles: Boolean = false, goal: MonthGoal = byDistance, day: LocalDate = today) =
        runTotals(runs.toList(), span, day, zone, miles, goal) { it.km }

    private fun RunTotals.own() = bars.map { it.own }

    private fun runGraph(run: Run) = runGraph(run, miles = false)

    @Test fun weekGoesFromMondayToSunday() {
        val t = totals(
            RunSpan.Week,
            run("2026-12-24T07:30:00", 2.1), run("2026-12-21T00:00:00", 4.2), run("2026-12-20T23:59:00", 9.0),
        )
        assertEquals(listOf(420L, 0L, 0L, 210L, 0L, 0L, 0L), t.own())
        assertTrue(t.bars.all { it.before == 0L })
        assertEquals(3, t.now)
        assertEquals("this week · 20 min · 2 runs", t.line)
        assertEquals("6.30 km", t.big)
        assertEquals(listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun"), t.labels)
        assertEquals("the best day", 420L, t.top)
        assertNull("the goal is for a month", t.goal)
        assertNull(t.goalText)
    }

    @Test fun weekByTime() {
        val t = totals(RunSpan.Week, run("2026-12-24T07:30:00", 2.1), run("2026-12-21T00:00:00", 4.2, durationS = 3600), goal = byTime)
        assertEquals("1 h 10 min", t.big)
        assertEquals("this week · 6.30 km · 2 runs", t.line)
        assertEquals(listOf(3600L, 0L, 0L, 600L, 0L, 0L, 0L), t.own())
    }

    @Test fun monthClimbsTowardTheDistance() {
        val t = totals(
            RunSpan.Month,
            run("2026-12-24T07:30:00", 2.0), run("2026-12-03T07:30:00", 1.0), run("2026-12-03T17:30:00", 4.0),
            run("2026-12-01T00:00:00", 3.0), run("2026-11-30T23:59:00", 8.0),
        )
        assertEquals(31, t.bars.size)
        assertEquals(listOf(DayBar(0, 300), DayBar(300, 0), DayBar(300, 500), DayBar(800, 0)), t.bars.take(4))
        assertEquals(DayBar(800, 200), t.bars[23])
        assertEquals("nothing for days to come", List(7) { DayBar(0, 0) }, t.bars.drop(24))
        assertEquals(23, t.now)
        assertEquals("10.00 km", t.big)
        assertEquals("of 95 km · 40 min · 4 runs", t.line)
        assertEquals(listOf(9500L, 9500L), listOf(t.goal, t.top))
        assertEquals("95 km", t.goalText)
    }

    @Test fun monthClimbsTowardTheTime() {
        val t = totals(RunSpan.Month, run("2026-12-24T07:30:00", 2.0, durationS = 5400), run("2026-12-03T07:30:00", null, durationS = 1859), goal = byTime)
        assertEquals("2 h", t.big)
        assertEquals("of 10 h · 2.00 km · 2 runs", t.line)
        assertEquals(DayBar(1859, 5400), t.bars[23])
        assertEquals(listOf(36_000L, 36_000L), listOf(t.goal, t.top))
        assertEquals("10 h", t.goalText)
    }

    @Test fun moreThanTheGoalStillFits() {
        val t = totals(RunSpan.Month, run("2026-12-24T07:30:00", 60.0), run("2026-12-03T07:30:00", 60.0))
        assertEquals(listOf(9500L, 12_000L), listOf(t.goal, t.top))
    }

    @Test fun monthWithoutAKnownGoal() {
        val t = totals(RunSpan.Month, run("2026-12-24T07:30:00", 2.0), goal = MonthGoal(byTime = false, tenths = null, minutes = 600))
        assertEquals("this month · 10 min · 1 run", t.line)
        assertNull(t.goal)
        assertEquals(200L, t.top)
        val none = totals(RunSpan.Month, goal = MonthGoal(byTime = false, tenths = 0, minutes = 0))
        assertEquals("this month · no runs", none.line)
        assertNull(none.goal)
        assertTrue("to divide by", none.top > 0)
    }

    /** Every fifth day and today, which takes the place of one right beside it. */
    @Test fun daysOfTheMonthBelow() {
        fun shown(day: String) = LocalDate.parse(day).let { d -> totals(RunSpan.Month, day = d).labels.filter { it.isNotEmpty() } }
        assertEquals(listOf("1", "5", "10", "15", "20", "24", "30"), shown("2026-12-24"))
        assertEquals(listOf("1", "5", "10", "15", "20", "25", "30"), shown("2026-12-25"))
        assertEquals(listOf("1", "5", "10", "13", "15", "20", "25"), shown("2027-02-13"))
        assertEquals(listOf("2", "5", "10", "15", "20", "25", "30"), shown("2026-12-02"))
        assertEquals(28, totals(RunSpan.Month, day = LocalDate.of(2027, 2, 13)).labels.size)
    }

    @Test fun firstDays() {
        val friday = LocalDate.of(2027, 1, 1)
        assertEquals(LocalDate.of(2026, 12, 28), firstDay(RunSpan.Week, friday))
        assertEquals(friday, firstDay(RunSpan.Month, friday))
    }

    @Test fun runWithoutDistanceCountsAsRun() {
        val t = totals(RunSpan.Week, run("2026-12-24T07:30:00", null, durationS = 60))
        assertEquals("this week · 1 min · 1 run", t.line)
        assertEquals("0.00 km", t.big)
        assertTrue(t.bars.all { it.own == 0L })
    }

    @Test fun noRunsThisWeek() = assertEquals("this week · no runs", totals(RunSpan.Week, run("2026-12-01T07:30:00", 3.0)).line)

    /** The list cuts off after two digits; adding up what it shows must give the total. */
    @Test fun totalIsTheSumOfWhatTheListShows() {
        assertEquals("0.20 km", totals(RunSpan.Week, run("2026-12-24T07:30:00", 0.1086), run("2026-12-24T09:30:00", 0.1086)).big)
    }

    private fun samples(n: Int, value: (Int) -> Pair<Int?, Int>) = List(n) { i -> value(i).let { (pace, cadence) -> Sample(i * 2, pace, cadence) } }

    @Test fun paceIsAveragedOverTenSecondsAtLeast() {
        val g = runGraph(run("2026-12-24T07:30:00", 1.0, samples = samples(30) { (if (it < 5) 300 else 360) to 160 }))!!
        assertEquals(listOf(300, 360, 360, 360, 360, 360), g.points)
        assertEquals("pace · fastest 5'00\" /km", g.caption)
        assertTrue(g.lowIsBetter)
    }

    @Test fun longRunHasSixtyPointsAtMost() {
        val g = runGraph(run("2026-12-24T07:30:00", 8.0, samples = samples(1400) { 360 to 160 }))!!
        assertTrue("${g.points.size}", g.points.size in 50..60)
    }

    @Test fun gapWhereThereIsNoPace() {
        val g = runGraph(run("2026-12-24T07:30:00", 1.0, samples = samples(30) { (if (it in 10..14) null else 360) to 160 }))!!
        assertEquals(listOf(360, 360, null, 360, 360, 360), g.points)
    }

    @Test fun cadenceIfPaceIsMostlyMissing() {
        val g = runGraph(run("2026-12-24T07:30:00", 0.3, samples = samples(30) { (if (it < 10) 749 else null) to if (it < 5) 80 else 100 }))!!
        assertEquals(listOf(80, 100, 100, 100, 100, 100), g.points)
        assertEquals("cadence · highest 100 spm", g.caption)
        assertEquals(false, g.lowIsBetter)
    }

    /** Standing still for a moment must not press the rest of the line flat. */
    @Test fun verySlowPointsAreAtTheEdge() {
        val g = runGraph(run("2026-12-24T07:30:00", 1.0, samples = samples(60) { (if (it in 10..14) 5000 else 360 + it) to 160 }))!!
        val heights = g.heights()
        assertEquals(0f, heights[2]!!, 0.001f)
        assertEquals(1f, heights[0]!!, 0.001f)
        assertTrue("${heights.last()}", heights.last()!! in 0.4f..0.95f)
    }

    @Test fun sameValueAllAlongIsInTheMiddle() {
        val g = runGraph(run("2026-12-24T07:30:00", 1.0, samples = samples(30) { 360 to 160 }))!!
        assertTrue(g.heights().all { it == 0.5f })
    }

    @Test fun noGraphWithoutEnoughData() {
        assertNull(runGraph(run("2026-12-24T07:30:00", 1.0)))
        assertNull(runGraph(run("2026-12-24T07:30:00", null, samples = samples(30) { null to 0 })))
        assertNull(runGraph(run("2026-12-24T07:30:00", null, samples = samples(8) { null to 90 })))
    }

    @Test fun totalsInMiles() {
        val t = totals(RunSpan.Week, run("2026-12-24T07:30:00", 1.609344), run("2026-12-21T07:30:00", 3.218688), miles = true)
        assertEquals("3.00 mi", t.big)
        assertEquals(listOf(200L, 0L, 0L, 100L, 0L, 0L, 0L), t.own())
        assertEquals("95 mi", totals(RunSpan.Month, miles = true).goalText)
    }

    @Test fun fastestPaceInMiles() {
        val g = runGraph(run("2026-12-24T07:30:00", 1.0, samples = samples(30) { 300 to 160 }), miles = true)!!
        assertEquals("pace · fastest 8'03\" /mi", g.caption)
    }
}
