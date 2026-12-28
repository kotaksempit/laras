package com.kotaksempit.laras.ui

import com.kotaksempit.laras.data.CHECK_DAYS
import com.kotaksempit.laras.data.Charging
import com.kotaksempit.laras.data.Finding
import com.kotaksempit.laras.data.SelfCheck
import com.kotaksempit.laras.data.StatusData
import com.kotaksempit.laras.protocol.SLOT_S
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.log10

/** How high the bar for [power] is, from 0 to 1, as in Casio's app: what matters is at the lower end, and there is a lot of light outside. */
fun powerHeight(power: Double): Float = when {
    power <= 0 -> 0.0
    power <= 10 -> power * 0.07
    power < 100 -> 0.7 + 0.3 * (log10(power) - 1)
    else -> 1.0
}.toFloat()

fun chargingTitle(c: Charging, enough: Double): String = when {
    c.average == null -> "no days yet"
    c.average >= enough -> "enough light"
    else -> "too little light"
}

fun chargingNote(c: Charging, read: Boolean): String = "charging · " + when {
    !read -> "read the next time the watch connects"
    c.average == null -> "the first day is not over yet"
    c.days == 7 -> "average of the last 7 days"
    else -> "only ${days(c.days)} so far"
}

private fun days(n: Int) = if (n == 1) "1 day" else "$n days"

/** `today 1:54 am` or `fri 25 dec · 7:30 am`. */
fun whenText(at: ZonedDateTime, today: LocalDate, h24: Boolean): String {
    val day = at.toLocalDate()
    return if (day == today) "today ${timeText(at, h24)}" else "${dayLabel(day, today)} · ${timeText(at, h24)}"
}

/** The day of the last radio time signal, and when that was: the watch only notes in which two hours. */
fun radioText(data: StatusData, today: LocalDate, zone: ZoneId, h24: Boolean): Pair<String, String>? {
    val from = data.slots.filterValues { it.radio }.keys.maxOrNull()?.let { Instant.ofEpochSecond(it * SLOT_S).atZone(zone) } ?: return null
    val day = from.toLocalDate()
    val times = "last time correction, ${timeText(from, h24)} to ${timeText(from.plusSeconds(SLOT_S), h24)}"
    return (if (day == today) "today" else dayLabel(day, today)) to times
}

/** Of the [days] of which something is known. */
fun tooEarlyNote(days: Int): String = "$days of $CHECK_DAYS days so far"

/** What a check found, in the row of the status page. */
fun checkShort(c: SelfCheck): String = when (c.worst) {
    Finding.Ok -> "ok"
    Finding.Charge -> "charge it"
    else -> "see more"
}

fun checkTitle(c: SelfCheck): String = when (c.worst) {
    Finding.Ok -> "no problems found"
    Finding.Charge -> "charge it"
    Finding.WornBattery -> "battery may be worn"
    Finding.WornCell -> "solar cell may be worn"
    Finding.Magnet -> "a magnet may be near"
    Finding.HandsStuck -> "the hands need a look"
}

/** In the list of earlier checks. */
fun checkLine(c: SelfCheck): String = if (c.worst == Finding.Ok) "ok" else checkTitle(c)

fun batteryNote(f: Finding): String = when (f) {
    Finding.Ok -> "keeps its charge"
    Finding.Charge -> "low. put the watch in bright light"
    else -> "low for 30 days in spite of enough light. casio can replace it"
}

fun solarNote(f: Finding): String = when (f) {
    Finding.Ok -> "no sign of a problem"
    Finding.Charge -> "too little light lately"
    else -> "hardly any power for 30 days. if the watch was in the light, have it looked at"
}

fun handsNote(f: Finding): String = when (f) {
    Finding.Ok -> "always where they should be"
    Finding.Magnet -> "were off in the last 30 days. keep the watch away from magnets, as in bags and speakers"
    else -> "off for more than 30 days. have the watch looked at"
}

fun findingWord(f: Finding): String = when (f) {
    Finding.Ok -> "ok"
    Finding.Charge -> "charge it"
    else -> "problem"
}
