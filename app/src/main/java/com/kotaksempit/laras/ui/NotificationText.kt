package com.kotaksempit.laras.ui

import com.kotaksempit.laras.sync.MessageRules

/** What the watch can beep or vibrate for, with the bits of [com.kotaksempit.laras.protocol.Setting.SOUND_FOR]. */
enum class AlertKind(val label: String, val bits: Int, val note: String? = null) {
    Calls("calls", 0x0001),
    Messages("messages", 0x0002, "from all other apps"),
    Alarms("alarms", 0x0200),
    Timer("timer", 0x0400),
    AutoLap("auto lap", 0x0040),
    AutoPause("auto pause", 0x0080),
    Calories("calorie alert", 0x0004),
    Times("time alerts", 0x0018, "time 1 and time 2"),
}

private const val OFF = 0
private const val SOME = 1
private const val ON = 2

/** Also kinds this watch has not got. */
private const val ALL_BITS = 0x1FFF

/** Sound or vibration as the watch keeps it: [mode] 0 off, 1 for the kinds in [bits], 2 on. */
data class Alerting(val mode: Int, val bits: Int) {
    private val now get() = when (mode) {
        OFF -> 0
        SOME -> bits
        else -> ALL_BITS
    }

    fun isOn(kind: AlertKind): Boolean = now and kind.bits == kind.bits

    val all: Boolean get() = AlertKind.entries.all(::isOn)

    fun with(kind: AlertKind, on: Boolean): Alerting {
        val new = Alerting(SOME, if (on) now or kind.bits else now and kind.bits.inv())
        return if (new.all) withAll(true) else if (AlertKind.entries.none(new::isOn)) withAll(false) else new
    }

    fun withAll(on: Boolean): Alerting = if (on) Alerting(ON, ALL_BITS) else copy(mode = OFF)
}

fun appsText(rules: MessageRules): String {
    val n = rules.except.size
    return if (rules.apps) (if (n == 0) "all" else "all but $n") else if (n == 0) "none" else "only $n"
}

/** Null while the watch has not told. */
fun alertingText(sound: Alerting?, vibration: Alerting?): String? {
    if (sound == null || vibration == null) return null
    fun some(a: Alerting) = !a.all && AlertKind.entries.any(a::isOn)
    return when {
        some(sound) || some(vibration) -> "custom"
        sound.all && vibration.all -> "on"
        sound.all -> "sound"
        vibration.all -> "vibration"
        else -> "off"
    }
}

fun onWatchText(there: Int, leaving: Int): String = when {
    leaving > 0 -> "clearing"
    there == 0 -> "none"
    there == 1 -> "1 message"
    else -> "$there messages"
}

private const val SCRIPTS = 4

/** The order of CJK shapes with [first] in front. */
fun scriptOrder(order: List<Int>, first: Int): List<Int> = (listOf(first) + order + (0 until SCRIPTS)).distinct()

class PhoneApp(val id: String, val name: String)

/** Those with a word in their name that begins like [query]; then those that have it anywhere. */
fun matching(apps: List<PhoneApp>, query: String): List<PhoneApp> {
    val q = query.trim()
    if (q.isEmpty()) return apps
    val (begins, rest) = apps.partition { app -> app.name.startsWith(q, ignoreCase = true) || app.name.contains(" $q", ignoreCase = true) }
    return begins + rest.filter { it.name.contains(q, ignoreCase = true) }
}
