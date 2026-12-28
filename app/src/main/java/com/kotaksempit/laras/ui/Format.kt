package com.kotaksempit.laras.ui

import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.data.OnWatch
import com.kotaksempit.laras.data.Preset
import com.kotaksempit.laras.data.Run
import com.kotaksempit.laras.data.ShownDistance
import com.kotaksempit.laras.protocol.LONGEST_TIMER_S
import com.kotaksempit.laras.protocol.TideSetting
import com.kotaksempit.laras.protocol.TimerSet
import com.kotaksempit.laras.protocol.WatchModel
import com.kotaksempit.laras.tide.Port
import com.kotaksempit.laras.tide.Ports
import com.kotaksempit.laras.tide.Turn
import com.kotaksempit.laras.zone.CityTables
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

val hhmm: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

fun gmtLabel(offset: ZoneOffset): String {
    val total = offset.totalSeconds / 60
    if (total == 0) return "GMT"
    val sign = if (total < 0) "-" else "+"
    val h = kotlin.math.abs(total) / 60
    val m = kotlin.math.abs(total) % 60
    return if (m == 0) "GMT$sign$h" else "GMT$sign$h:%02d".format(m)
}

fun homeCityName(tables: CityTables, zone: ZoneId = ZoneId.systemDefault()): String =
    tables.homeCityFor(zone)?.name?.let(CityTables::titleCase) ?: zone.id

fun alarmMenuLabel(model: WatchModel): String = if (model.alarmClasses.size > 1) "alarms" else "alarm"

/** How the owner lets the phone find a new watch, from Casio's manuals. */
fun pairStep(model: WatchModel): String = when (model) {
    WatchModel.MTG_B4000 -> MTG_CONNECTS
    WatchModel.GBX_100 -> "hold A (top left button) for 2 seconds. choose PAIRING, then CONNECT: up with A, down with C (bottom left), choose with B (top right)"
}

/** The manual says 2.5 seconds or more. With the place of the button: not everybody knows their letters. */
private const val MTG_CONNECTS = "hold C (bottom left button) for 3 seconds"

/** What the owner does to connect a watch that is paired already, or null if it connects by itself. */
fun connectStep(model: WatchModel): String? = when (model) {
    WatchModel.MTG_B4000 -> MTG_CONNECTS
    WatchModel.GBX_100 -> null
}

/** What to do when the watch is not connected. */
fun notConnectedHint(model: WatchModel): String =
    connectStep(model)?.let { "to connect, $it" } ?: "waiting for the watch to come in range"

/** `synced 07:12`, `not synced yet`, or the last failure, in plain words. */
fun syncLine(state: WatchUiState, h24: Boolean): String {
    val s = state.snapshot
    if (s.needsRepair) return "pair again"
    val last = s.lastSyncEpochMs?.let { "synced ${timeText(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()), h24)}" }
    val failed = s.lastResult?.takeIf { it.startsWith("failed") }
    return failed ?: last ?: "not synced yet"
}

fun autoLabel(state: WatchUiState): String = when (state.snapshot.autoAdjust) {
    false -> "auto sync off"
    else -> "auto sync on"
}

private val dayFormat = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

/** `6,482`. */
fun groupDigits(n: Int): String = n.toString().reversed().chunked(3).joinToString(",").reversed()

/** `mon 21 dec`. */
fun dayLabel(d: LocalDate): String = dayFormat.format(d).lowercase(Locale.ENGLISH)

/** With the year for days a year or more before [today]. */
fun dayLabel(d: LocalDate, today: LocalDate): String = dayLabel(d) + if (d > today.minusYears(1)) "" else " ${d.year}"

/** `updated 14:05`, with the day if that was not [today]. */
fun updatedLine(readAtMs: Long, today: LocalDate, zone: ZoneId, h24: Boolean): String {
    val at = Instant.ofEpochMilli(readAtMs).atZone(zone)
    val day = at.toLocalDate()
    return if (day == today) "updated ${timeText(at, h24)}" else "updated ${dayLabel(day)} ${timeText(at, h24)}"
}

/** What the watch is set to show; the app shows the same. Everything is kept in km, kcal and cm. */
data class Units(val miles: Boolean = false, val kJ: Boolean = false, val tideFeet: Boolean = false)

private const val KM_PER_MILE = 1.609344
private const val KJ_PER_KCAL = 4.184
private const val CM_PER_FOOT = 30.48

fun distanceUnit(miles: Boolean): String = if (miles) "mi" else "km"

private fun Double.inUnit(miles: Boolean) = if (miles) this / KM_PER_MILE else this

/** `0.10 km` for 0.1086, or in miles: cut off, not rounded, as on the watch. */
fun kmText(km: Double, miles: Boolean): String = hundredthsText(hundredths(km, miles), miles)

fun hundredths(km: Double, miles: Boolean): Long = (km.inUnit(miles) * 100 + 0.001).toLong() // a stored 4.2 is slightly less than that

fun hundredthsText(n: Long, miles: Boolean): String = "${groupDigits((n / 100).toInt())}.${"%02d".format(n % 100)} ${distanceUnit(miles)}"

/** `257 kcal` or `1,075 kJ`. */
fun energyText(kcal: Int, kJ: Boolean): String = if (kJ) "${groupDigits((kcal * KJ_PER_KCAL).roundToInt())} kJ" else "${groupDigits(kcal)} kcal"

/** `3:00`, `1:02:03`. */
fun durationText(seconds: Int): String {
    val h = seconds / 3600
    val m = seconds / 60 % 60
    val s = "%02d".format(seconds % 60)
    return if (h > 0) "$h:${"%02d".format(m)}:$s" else "$m:$s"
}

/** `27'37"`, as on the watch; for a mile if in [miles]. */
fun paceText(secondsPerKm: Int, miles: Boolean): String {
    val s = if (miles) (secondsPerKm * KM_PER_MILE).roundToInt() else secondsPerKm
    return "${s / 60}'${"%02d".format(s % 60)}\""
}

/** `wed 23 dec · 12:21`. */
fun runTitle(run: Run, zone: ZoneId, h24: Boolean): String {
    val at = Instant.ofEpochSecond(run.start).atZone(zone)
    return "${dayLabel(at.toLocalDate())} · ${timeText(at, h24)}"
}

private const val SLOWEST_PACE_S = 100 * 60

/** The watch's pace, or one that fits the phone's distance if that is what we show. None if too slow to mean anything. */
private fun shownPace(run: Run, distance: ShownDistance?, miles: Boolean): String? =
    (if (distance?.byPhone == true) (run.durationS / distance.km).toInt() else run.paceS)?.takeIf { it < SLOWEST_PACE_S }?.let { paceText(it, miles) }

/** `0.10 km · 3:00 · 27'37"`, without what was not recorded. */
fun runSummary(run: Run, distance: ShownDistance?, units: Units): String =
    listOfNotNull(distance?.let { kmText(it.km, units.miles) }, durationText(run.durationS), shownPace(run, distance, units.miles)).joinToString(" · ")

/** The lines below a run's distance. */
fun runDetails(run: Run, distance: ShownDistance?, units: Units): List<String> = listOf(
    listOfNotNull(durationText(run.durationS), shownPace(run, distance, units.miles)?.let { "$it /${distanceUnit(units.miles)}" }),
    listOfNotNull(run.kcal?.let { energyText(it, units.kJ) }, run.cadence?.let { "$it spm" }),
).filter { it.isNotEmpty() }.map { it.joinToString(" · ") }

/** Seconds of a timer as typed; an empty field counts as 0. Null if the watch cannot hold it. */
fun parseTime(minutes: String, seconds: String): Int? {
    val m = minutes.ifEmpty { "0" }.toIntOrNull()?.takeIf { it in 0..60 } ?: return null
    val s = seconds.ifEmpty { "0" }.toIntOrNull()?.takeIf { it in 0..59 } ?: return null
    return (m * 60 + s).takeIf { it in 1..LONGEST_TIMER_S }
}

/** The two numbers of a time such as `3:00`, as pasted into one of its fields; null if [text] is anything else. */
fun pastedTime(text: String): Pair<String, String>? =
    Regex("\\D*(\\d{1,2})\\D+(\\d{1,2})\\D*").matchEntire(text)?.destructured?.let { (first, second) -> first to second }

/** The first number in [text], no longer than two digits. */
fun twoDigits(text: String): String = text.dropWhile { it !in '0'..'9' }.takeWhile { it in '0'..'9' }.take(2)

/** Hour and minute of an alarm as typed; [pm] is null for `0` to `23`. Null if there is no such time. */
fun parseAlarm(hour: String, minute: String, pm: Boolean?): Pair<Int, Int>? {
    val m = minute.toIntOrNull()?.takeIf { it in 0..59 } ?: return null
    val h = hour.toIntOrNull() ?: return null
    if (pm == null) return if (h in 0..23) h to m else null
    return if (h in 1..12) (h % 12 + if (pm) 12 else 0) to m else null
}

const val PRESET_NAME = 15 // keeps the large letters of the timer page large

/** What was [typed], cut off after [most] letters. */
fun shortName(typed: String, most: Int): String = typed.take(most).dropLastWhile { it.isHighSurrogate() }

fun presetTitle(p: Preset): String = p.name.ifBlank { "no name" }

fun onWatchTitle(on: OnWatch): String = when (on) {
    OnWatch.Unknown -> "not read yet"
    OnWatch.Empty -> "no timer"
    is OnWatch.Is -> presetTitle(on.preset)
    is OnWatch.Older -> presetTitle(on.preset)
    is OnWatch.Other -> "not one of your presets"
}

/** `RUN 3:00 · WALK 2:00 · 5 x`. */
fun timersLine(set: TimerSet): String =
    (set.timers.map { "${it.name} ${durationText(it.seconds)}" } + listOfNotNull("${set.repeat} x".takeIf { set.repeat > 1 })).joinToString(" · ")

/** What there is to say about sending; [waiting] is the name of what the watch does not have yet, [arrived] of what it just got. */
fun timerMessage(waiting: String?, connected: Boolean, sending: Boolean, arrived: String?): Message? = when {
    waiting != null && sending -> Message("sending $waiting…", Sign.Going) // also while connecting
    waiting != null && !connected -> Message("waiting for watch · $waiting")
    waiting != null -> Message("the watch did not take $waiting · reset the timer on the watch first, then send again", Sign.Failed)
    arrived != null -> Message("$arrived is on the watch", Sign.Done)
    else -> null
}

/** The tide a watch shows. We have no names for ports that Casio's app sent. */
fun tideTitle(tide: TideSetting?, ports: Ports): String = when (tide?.source) {
    null -> "not read yet"
    TideSetting.SENT_PORT -> ports.find(tide.sentPort)?.name?.lowercase() ?: "set by another app"
    TideSetting.OWN_PORT -> "one of the watch's own ports"
    in 1..3 -> "your own point ${tide.source}"
    else -> "not known"
}

/** `selangor, malaysia`. */
fun portWhere(p: Port): String = listOf(p.place, p.country).filter { it.isNotEmpty() }.distinct().joinToString(", ").lowercase()

/** [portWhere], with the position if another port would read the same. */
fun portWhere(p: Port, among: Ports): String {
    if (!among.hasTwin(p)) return portWhere(p)
    return "${portWhere(p)} · ${degrees(p.lat, "n", "s")} ${degrees(p.lon, "e", "w")}"
}

private fun degrees(value: Double, positive: String, negative: String) =
    String.format(Locale.ROOT, "%.3f %s", abs(value), if (value < 0) negative else positive)

/** What a [Message] begins with: something is under way, or how it went. */
enum class Sign { Going, Done, Failed }

/** A line beside `back`. */
data class Message(val text: String, val sign: Sign? = null)

/** What there is to say about sending; [waiting] is the port the watch does not show yet. */
fun tideMessage(waiting: String?, connected: Boolean, sending: Boolean, busy: Boolean): Message? = when {
    waiting == null -> null
    busy -> Message("the watch is busy. switch it to the time · trying $waiting again", Sign.Going)
    sending -> Message("sending $waiting…", Sign.Going) // also while connecting
    !connected -> Message("waiting for watch · $waiting")
    else -> Message("the watch did not take $waiting · switch it to the time, then send again", Sign.Failed)
}

/** Whether the port [asked] for on this page is on the watch now. */
fun arrived(asked: Int?, waiting: Int?, shown: Int?): Boolean = asked != null && waiting == null && shown == asked

/** `38 km` or `24 mi`. */
fun distanceText(km: Double, miles: Boolean): String {
    val far = km.inUnit(miles)
    return "${if (far < 1) "under 1" else groupDigits(far.roundToInt())} ${distanceUnit(miles)}"
}

private val hour12 = DateTimeFormatter.ofPattern("h:mm")

private fun Instant.toMinute(zone: ZoneId) = plusSeconds(30).atZone(zone)

private fun ZonedDateTime.clock(h24: Boolean) = format(if (h24) hhmm else hour12)
private fun ZonedDateTime.half() = half(hour)
private fun half(hour: Int) = if (hour < 12) "am" else "pm"

/** `14:05` or `2:05 pm`. */
fun timeText(at: ZonedDateTime, h24: Boolean): String = at.clock(h24) + if (h24) "" else " ${at.half()}"

/** Below a day, from its start to its end. */
fun dayHours(h24: Boolean): List<String> = if (h24) listOf("0", "6", "12", "18", "24") else listOf("12 am", "6 am", "12 pm", "6 pm", "12 am")

/** `07:05` with nothing, or `7:05` with `am`. */
fun alarmTime(hour: Int, minute: Int, h24: Boolean): Pair<String, String> =
    LocalTime.of(hour, minute).let { if (h24) hhmm.format(it) to "" else hour12.format(it) to half(hour) }

/** `07:21`, or `7:21` without [h24], to the nearest minute. */
fun clockTime(at: Instant, zone: ZoneId, h24: Boolean): String = at.toMinute(zone).clock(h24)

/** `am` or `pm`, for below a [clockTime]. */
fun halfOfDay(at: Instant, zone: ZoneId): String = at.toMinute(zone).half()

/** `05:40`, in the port's own [zone]. */
fun turnTime(t: Turn, zone: ZoneId, h24: Boolean): String = clockTime(t.at, zone, h24)

/** `497 cm`, or `16.3 ft`. */
private fun tideText(cm: Double, feet: Boolean) =
    if (feet) String.format(Locale.ROOT, "%.1f ft", (cm * 10 / CM_PER_FOOT).roundToInt() / 10.0) else "${cm.roundToInt()} cm"

/** `497 cm · tomorrow`, after `am` or `pm` without [h24]. */
fun turnDetail(t: Turn, now: Instant, zone: ZoneId, h24: Boolean, feet: Boolean): String {
    val local = t.at.toMinute(zone)
    val day = when (val days = ChronoUnit.DAYS.between(now.atZone(zone).toLocalDate(), local.toLocalDate())) {
        0L -> ""
        1L -> " · tomorrow"
        else -> " · in $days days"
    }
    return "${if (h24) "" else "${local.half()} · "}${tideText(t.heightCm, feet)}$day"
}

/** Says so if the port's clocks differ from the phone's. */
fun portTimeHint(p: Port, now: Instant, phone: ZoneId, h24: Boolean): String? {
    val there = now.atZone(ZoneId.of(p.zone))
    return if (there.offset == now.atZone(phone).offset) null else "in local time, now ${timeText(there, h24)}"
}

enum class SendState { Ready, There, Going, Blocked }

/** What the `send` of port [no] does, with [shown] on the watch and [waiting] to get there. One goes out at a time. */
fun sendState(no: Int, shown: Int?, waiting: Int?, sending: Boolean): SendState = when {
    no == shown && (waiting == null || sending) -> SendState.There
    !sending -> SendState.Ready
    no == waiting -> SendState.Going
    else -> SendState.Blocked
}
