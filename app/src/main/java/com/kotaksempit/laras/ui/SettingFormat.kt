package com.kotaksempit.laras.ui

import com.kotaksempit.laras.protocol.Profile
import com.kotaksempit.laras.protocol.WatchModel
import com.kotaksempit.laras.protocol.withFeet
import com.kotaksempit.laras.protocol.withPounds
import java.time.DateTimeException
import java.time.LocalDate

private const val INCHES_PER_FOOT = 12

/** `22:00` or `10:00 pm`. */
fun hourText(hour: Int, h24: Boolean): String = when {
    hour !in 0..23 -> "not set"
    h24 -> "$hour:00"
    else -> alarmTime(hour, 0, h24 = false).let { (time, half) -> "$time $half" }
}

/** `0.5 km`, `1 mi`: the watch keeps the number in the unit it shows. */
fun lapText(tenths: Int, miles: Boolean): String = "${tenths / 10}${if (tenths % 10 == 0) "" else ".${tenths % 10}"} ${distanceUnit(miles)}"

/** `45 min`, `10 h`, `1 h 30 min`. */
fun timeText(minutes: Int): String =
    listOfNotNull("${minutes / 60} h".takeIf { minutes >= 60 }, "${minutes % 60} min".takeIf { minutes % 60 != 0 || minutes < 60 }).joinToString(" ")

/** Both monthly goals; null until both are known. */
fun monthText(tenths: Int?, minutes: Int?, miles: Boolean): String? =
    if (tenths == null || minutes == null) null else "${lapText(tenths, miles)} · ${timeText(minutes)}"

/** Goes in front of the line under today's steps. */
fun goalLine(goal: Int?): String = if (goal == null || goal <= 0) "" else "of ${groupDigits(goal)} · "

/** What a place on a run screen can show, by the watch's number, in the order of its menu. */
val FACE_ITEMS: Map<Int, String> = linkedMapOf(
    0 to "split time", 1 to "distance", 2 to "pace", 3 to "lap time", 4 to "lap distance", 5 to "lap pace",
    6 to "average pace", 7 to "speed", 8 to "average speed", 9 to "calories", 0x12 to "time", 0x13 to "date",
)

fun faceItem(n: Int): String = FACE_ITEMS[n] ?: "other"

/** 0 is off. */
const val ALERT_ONCE = 1
const val ALERT_REPEAT = 2

/** Which of the alerts, by name and state, are on. */
fun alertsText(states: List<Pair<String, Int?>>): String = when {
    states.any { it.second == null } -> "–"
    states.all { it.second != 0 } -> "all"
    else -> states.filter { it.second != 0 }.joinToString { it.first }.ifEmpty { "off" }
}

/** In the order they are offered. */
val ALERT_STATES: List<Pair<Int, String>> = listOf(0 to "off", ALERT_ONCE to "once", ALERT_REPEAT to "repeating")

/** How far a page of settings has got, or null if there is nothing to say. [asked]: something was changed here just now. */
fun settingMessage(
    waiting: Boolean, connected: Boolean, notKept: Boolean, known: Boolean, busy: Boolean, model: WatchModel, asked: Boolean = false,
): Message? = when {
    waiting && !connected -> Message(connectStep(model)?.let { "to send it, $it" } ?: "goes to the watch once it is in range")
    waiting -> Message(if (busy) "leave the settings on the watch first, then it goes out" else "sending…", Sign.Going)
    notKept -> Message("the watch did not keep that", Sign.Failed)
    asked -> Message("saved on the watch", Sign.Done)
    known -> null
    connected -> Message("reading…", Sign.Going)
    else -> Message(notConnectedHint(model))
}

/** Stays until the watch has left its settings. */
val LEAVE_FIRST = Message("leave the settings on the watch first, then try again", Sign.Failed)

/** How changing a unit of the profile went; [kept] is null without an answer. [busy]: the watch is in its settings. */
fun unitOutcome(kept: Boolean?, busy: Boolean): Message = when {
    kept == null -> Message("no answer from the watch", Sign.Failed)
    kept -> Message("saved on the watch", Sign.Done)
    busy -> LEAVE_FIRST
    else -> Message("the watch did not keep that", Sign.Failed)
}

/**
 * The units page has two kinds of rows: those [stored] tells about, [waiting] while one of them is to be sent, and those
 * kept with the profile, [sending] now or with the [outcome] of just now. [asked]: the watch was asked whether a profile is [given].
 */
fun unitMessage(
    sending: Boolean, waiting: Boolean, outcome: Message?, stored: Message?, connected: Boolean, given: Boolean, asked: Boolean, model: WatchModel,
): Message? = when {
    sending -> Message("sending…", Sign.Going)
    else -> pageMessage(waiting, outcome, stored, connected, model) ?: when {
        given -> null
        asked -> Message("fill in the profile first")
        else -> Message("reading…", Sign.Going)
    }
}

/** What comes first of what is [waiting] to be sent, the [outcome] of something else done here, and what else is [stored]. */
fun pageMessage(waiting: Boolean, outcome: Message?, stored: Message?, connected: Boolean, model: WatchModel): Message? =
    (if (waiting) stored else outcome ?: stored) ?: if (connected) null else Message(notConnectedHint(model))

const val DROP_HINT = "not saved · back again to drop the changes"

/** What was typed on the profile page comes before what is [stored]. */
fun profileMessage(leaving: Boolean, valid: Boolean, given: Boolean, changed: Boolean, stored: Message?): Message? = when {
    leaving -> Message(DROP_HINT)
    !valid && !given -> Message("no profile yet. fill in everything")
    !valid -> Message("check the numbers")
    changed -> null
    else -> stored
}

/** A [Profile] as typed. [height] is in centimetres, or feet with [inches]. Must not be stored or logged. */
data class ProfileDraft(
    val height: String,
    val inches: String,
    val weight: String,
    val day: String,
    val month: String,
    val year: String,
    val female: Boolean,
    val rightWrist: Boolean,
) {
    override fun toString() = "ProfileDraft(hidden)"
}

fun profileDraft(p: Profile): ProfileDraft {
    fun text(n: Int) = if (n == 0) "" else "$n"
    return ProfileDraft(
        height = text(if (p.feet) p.height / INCHES_PER_FOOT else p.height),
        inches = if (p.feet && p.height > 0) "${p.height % INCHES_PER_FOOT}" else "",
        weight = text(p.weight),
        day = text(p.day), month = text(p.month), year = text(p.year),
        female = p.female, rightWrist = p.rightWrist,
    )
}

/** What was typed so far, after switching between metric ([from] or [to] false) and imperial. */
fun ProfileDraft.inUnits(from: Boolean, to: Boolean): ProfileDraft {
    if (from == to) return this
    val tall = height.toIntOrNull()?.let { if (from) it * INCHES_PER_FOOT + (inches.toIntOrNull() ?: 0) else it } ?: 0
    val typed = Profile(female, rightWrist, feet = from, pounds = from, joules = false, tall, weight.toIntOrNull() ?: 0, 0, 0, 0)
    val new = profileDraft(typed.withFeet(to).withPounds(to))
    return copy(height = new.height, inches = new.inches, weight = new.weight)
}

/** [draft] is [typed] in other units. Switching back restores what was typed, unless it was changed in between. */
class Switched(private val typed: ProfileDraft, before: Switched?, toImperial: Boolean) {
    val draft: ProfileDraft = typed.inUnits(from = !toImperial, to = toImperial).let { new ->
        val old = before ?: return@let new
        val sameHeight = typed.height == old.draft.height && typed.inches == old.draft.inches
        new.copy(
            height = if (sameHeight) old.typed.height else new.height,
            inches = if (sameHeight) old.typed.inches else new.inches,
            weight = if (typed.weight == old.draft.weight) old.typed.weight else new.weight,
        )
    }
}

/** [d] in the units of [from]; null if something is missing or cannot be right. */
fun parseProfile(d: ProfileDraft, from: Profile, today: LocalDate): Profile? {
    val height = if (from.feet) {
        val inches = d.inches.toIntOrNull()?.takeIf { it in 0 until INCHES_PER_FOOT } ?: return null
        (d.height.toIntOrNull() ?: return null) * INCHES_PER_FOOT + inches
    } else {
        d.height.toIntOrNull() ?: return null
    }
    val weight = d.weight.toIntOrNull() ?: return null
    if (height !in if (from.feet) 40..98 else 100..250) return null
    if (weight !in if (from.pounds) 45..550 else 20..250) return null
    val born = try {
        LocalDate.of(d.year.toIntOrNull() ?: return null, d.month.toIntOrNull() ?: return null, d.day.toIntOrNull() ?: return null)
    } catch (_: DateTimeException) {
        return null
    }
    if (born.year < 1900 || born > today) return null
    return from.copy(
        height = height, weight = weight, year = born.year, month = born.monthValue, day = born.dayOfMonth,
        female = d.female, rightWrist = d.rightWrist,
    )
}
