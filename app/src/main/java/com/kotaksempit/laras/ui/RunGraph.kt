package com.kotaksempit.laras.ui

import com.kotaksempit.laras.data.Run
import com.kotaksempit.laras.data.Sample
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the graph on the runs page covers, a bar for each day. */
enum class RunSpan(val title: String) { Week("week"), Month("month") }

/** What the watch counts toward its goal for the month: [byTime] or by distance. Null: a goal not known. */
class MonthGoal(val byTime: Boolean, val tenths: Int?, val minutes: Int?)

/** What was run on a day, and [before] it since the month began; always 0 in a week. */
data class DayBar(val before: Long, val own: Long)

/** [bars], [goal] and [top], the height of the graph, are in seconds, or in hundredths of a km or mile. [now] is today's bar. */
class RunTotals(
    val big: String, val line: String, val bars: List<DayBar>, val labels: List<String>, val now: Int, val top: Long,
    val goal: Long? = null, val goalText: String? = null,
)

/** This week's Monday, or the first of this month. */
fun firstDay(span: RunSpan, today: LocalDate): LocalDate = when (span) {
    RunSpan.Week -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    RunSpan.Month -> today.withDayOfMonth(1)
}

fun runTotals(
    runs: List<Run>, span: RunSpan, today: LocalDate, zone: ZoneId, miles: Boolean, goal: MonthGoal, km: (Run) -> Double?,
): RunTotals {
    val first = firstDay(span, today)
    val days = List(if (span == RunSpan.Week) 7 else today.lengthOfMonth()) { first.plusDays(it.toLong()) }
    val now = days.indexOf(today)
    val shown = runs.map { ChronoUnit.DAYS.between(first, Instant.ofEpochSecond(it.start).atZone(zone).toLocalDate()).toInt() to it }
        .filter { it.first in days.indices }
    fun far(run: Run) = km(run)?.let { hundredths(it, miles) } ?: 0
    val distance = hundredthsText(shown.sumOf { far(it.second) }, miles)
    val time = timeText(shown.sumOf { it.second.durationS } / 60)

    val own = LongArray(days.size)
    shown.forEach { (day, run) -> own[day] += if (goal.byTime) run.durationS.toLong() else far(run) }
    var sum = 0L
    val bars = own.mapIndexed { i, n -> DayBar(if (span == RunSpan.Month && i <= now) sum else 0, n).also { sum += n } }

    val tenths = goal.tenths?.takeIf { span == RunSpan.Month && !goal.byTime && it > 0 }
    val minutes = goal.minutes?.takeIf { span == RunSpan.Month && goal.byTime && it > 0 }
    val aim = tenths?.let { it * 10L } ?: minutes?.let { it * 60L }
    val aimText = tenths?.let { lapText(it, miles) } ?: minutes?.let(::timeText)
    val count = when (shown.size) {
        0 -> "no runs"
        1 -> "1 run"
        else -> "${shown.size} runs"
    }
    return RunTotals(
        big = if (goal.byTime) time else distance,
        line = listOfNotNull(
            aimText?.let { "of $it" } ?: "this ${span.title}",
            (if (goal.byTime) distance else time).takeIf { shown.isNotEmpty() },
            count,
        ).joinToString(" · "),
        bars = bars,
        labels = if (span == RunSpan.Week) days.map { word("EEE", it) } else days.indices.map { i -> if (hasLabel(i, now)) "${i + 1}" else "" },
        now = now,
        top = maxOf(1, aim ?: 0, bars.maxOf { it.before + it.own }),
        goal = aim,
        goalText = aimText,
    )
}

/** The first, every fifth and today's; the numbers of two days side by side would touch. */
private fun hasLabel(day: Int, now: Int) = day == now || (day == 0 || (day + 1) % 5 == 0) && abs(day - now) > 1

private fun word(pattern: String, d: LocalDate) = DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH).format(d).lowercase(Locale.ENGLISH)

/** A run's pace or cadence over time, in equal steps; null where there is none. */
class RunGraph(val caption: String, val points: List<Int?>, val lowIsBetter: Boolean) {
    /** 0 at the bottom, 1 at the top, where the better value is. */
    fun heights(): List<Float?> {
        val known = points.filterNotNull()
        // A pause would press the rest flat: what is far slower than usual lies at the bottom.
        val slowest = if (lowIsBetter) (known.sorted()[known.size / 2] * 1.5).roundToInt() else Int.MAX_VALUE
        val drawn = points.map { it?.coerceAtMost(slowest) }
        val low = drawn.filterNotNull().min()
        val high = drawn.filterNotNull().max()
        return drawn.map { v ->
            when {
                v == null -> null
                low == high -> 0.5f
                lowIsBetter -> (high - v).toFloat() / (high - low)
                else -> (v - low).toFloat() / (high - low)
            }
        }
    }
}

private const val MOST_POINTS = 60
private const val LEAST_POINTS = 3
private const val SHORTEST_STEP_S = 10

/** Pace, or cadence if the watch had no pace for most of the run, as it does indoors. Null if there is too little of both. */
fun runGraph(run: Run, miles: Boolean): RunGraph? {
    val last = run.samples.maxOfOrNull { it.at } ?: return null
    val step = maxOf(SHORTEST_STEP_S, last / MOST_POINTS + 1)
    fun points(value: (Sample) -> Int?): List<Int?> {
        val steps = run.samples.groupBy({ it.at / step }, value)
        return List(last / step + 1) { i -> steps[i]?.filterNotNull()?.takeIf { it.isNotEmpty() }?.average()?.roundToInt() }
    }
    if (run.samples.count { it.paceS != null } * 2 >= run.samples.size) {
        val pace = points { it.paceS }
        if (pace.count { it != null } >= LEAST_POINTS) {
            return RunGraph("pace · fastest ${paceText(pace.filterNotNull().min(), miles)} /${distanceUnit(miles)}", pace, lowIsBetter = true)
        }
    }
    val cadence = points { it.cadence }
    val most = cadence.filterNotNull().max()
    if (most == 0 || cadence.count { it != null } < LEAST_POINTS) return null
    return RunGraph("cadence · highest $most spm", cadence, lowIsBetter = false)
}
