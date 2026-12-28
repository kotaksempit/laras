package com.kotaksempit.laras.ui

import kotlin.math.abs

/** One number to swipe or type: its [values], how each is shown, and the [unit] after it. */
class Wheel(val values: List<Int>, val unit: String = "", val typed: Boolean = true, val text: (Int) -> String = { "$it" })

/**
 * How a value is set in a panel: as one number or as two, each on its [wheels]. [range] is what may be set.
 * A value that is something else already, because the watch had it, can stay.
 */
class ValueInput(
    private val parts: List<Wheel>,
    val range: IntRange,
    val text: (Int) -> String,
    private val split: (Int) -> List<Int> = { listOf(it) },
    private val join: (List<Int>) -> Int = { it.single() },
) {
    /** What the wheels stand at for [value]. */
    fun picked(value: Int): List<Int> = split(value)

    fun wheels(now: Int): List<Wheel> = parts.zip(split(now)) { w, at ->
        if (at in w.values) w else Wheel((w.values + at).sorted(), w.unit, w.typed, w.text)
    }

    /** Where the wheels go from [picked], as nothing is beyond the most. */
    fun swiped(picked: List<Int>, now: Int): List<Int> =
        if (picked == split(now) || join(picked) <= range.last) picked else split(range.last)

    /** What is set with the wheels at [picked] when it was [now] before; null if that cannot be. */
    fun value(picked: List<Int>, now: Int): Int? = if (picked == split(now)) now else join(picked).takeIf { it in range }

    /** What the wheels stand at after [texts] were typed, each the nearest its wheel has; null if one is empty or beyond it. */
    fun typed(texts: List<String>, now: Int): List<Int>? = wheels(now).zip(texts) { w, text ->
        val n = text.toIntOrNull()?.takeIf { it in w.values.first()..w.values.last() } ?: return null
        w.values.minBy { abs(it - n) }
    }

    val hint: String get() = "${text(range.first)} to ${text(range.last)}"
}

private const val TENTHS = 10
private const val MINUTES = 60

/** Time in a run until an alert. */
val ALERT_TIME = ValueInput(
    listOf(Wheel((0..10).toList(), "h"), Wheel((0 until MINUTES).toList(), "min") { "%02d".format(it) }), 1..10 * MINUTES, ::timeText,
    split = { listOf(it / MINUTES, it % MINUTES) }, join = { (h, min) -> h * MINUTES + min },
)

/** A timer of a watch that has only one, in minutes. */
val PLAIN_TIMER = ValueInput(
    listOf(Wheel((0..24).toList(), "h"), Wheel((0 until MINUTES).toList(), "min") { "%02d".format(it) }), 1..24 * MINUTES, ::timeText,
    split = { listOf(it / MINUTES, it % MINUTES) }, join = { (h, min) -> h * MINUTES + min },
)

/** Goal for a month, in minutes. */
val MONTH_HOURS = ValueInput(
    listOf(Wheel((1..100).toList(), "h")), MINUTES..100 * MINUTES, ::timeText, split = { listOf(it / MINUTES) }, join = { it.single() * MINUTES },
)

val STEPS_A_DAY = ValueInput(listOf(Wheel((1000..50_000 step 1000).toList(), "steps", text = ::groupDigits)), 1000..50_000, ::groupDigits)

fun energyInput(kJ: Boolean): ValueInput {
    val values = if (kJ) 200..4000 step 200 else 50..1000 step 50
    val unit = if (kJ) "kJ" else "kcal"
    return ValueInput(listOf(Wheel(values.toList(), unit, text = ::groupDigits)), values.first..values.last, { "${groupDigits(it)} $unit" })
}

/** In tenths of a km or mile. */
fun lapInput(miles: Boolean) = ValueInput(
    listOf(Wheel((0..99).toList(), "."), Wheel((0 until TENTHS).toList(), distanceUnit(miles))), 1..999, { lapText(it, miles) },
    split = { listOf(it / TENTHS, it % TENTHS) }, join = { (whole, tenths) -> whole * TENTHS + tenths },
)

/** In tenths too, but set in whole ones. */
fun monthDistanceInput(miles: Boolean) = ValueInput(
    listOf(Wheel((1..999).toList(), distanceUnit(miles))), TENTHS..999 * TENTHS, { lapText(it, miles) },
    split = { listOf(it / TENTHS) }, join = { it.single() * TENTHS },
)

fun hourInput(h24: Boolean) = ValueInput(listOf(Wheel((0..23).toList(), typed = false) { hourText(it, h24) }), 0..23, { hourText(it, h24) })
