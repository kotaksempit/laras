package com.kotaksempit.laras.protocol

import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable
data class WatchTimer(val name: String, val seconds: Int)

/** Timers run one after another, then all of them again until done [repeat] times. */
@Serializable
data class TimerSet(val timers: List<WatchTimer>, val repeat: Int = 1) {
    val totalSeconds: Int get() = repeat * timers.sumOf { it.seconds }
}

const val TIMER_SLOTS = 5
const val MOST_REPEATS = 20
const val LONGEST_TIMER_S = 3600
/** Letters of a timer's name on the watch. */
const val TIMER_NAME = 14
private const val DAY_S = 24 * 3600
private const val NAME_BYTES = 18
private const val SLOT = 3
private const val NAME_SIGNS = "/+-_?&"

/** [text] in the letters the watch has; may be empty. */
fun cleanTimerName(text: String): String = text.uppercase(Locale.ROOT).replace(' ', '_')
    .filter { it in 'A'..'Z' || it in '0'..'9' || it in NAME_SIGNS }.take(TIMER_NAME)

private fun defaultName(slot: Int) = "WORKOUT_${slot + 1}"

/** This set as the watch will hold it. */
fun TimerSet.asSent() = copy(timers = timers.mapIndexed { i, t -> t.copy(name = cleanTimerName(t.name).ifEmpty { defaultName(i) }) })

/** Payloads of `2A` and of `44 01` to `44 05`, without class byte. Null if not understood. */
fun decodeTimers(settings: ByteArray, names: List<ByteArray>): TimerSet? {
    if (settings.size < 1 + TIMER_SLOTS * SLOT || names.size < TIMER_SLOTS || names.any { it.isEmpty() }) return null
    val timers = (0 until TIMER_SLOTS).mapNotNull { i ->
        val seconds = fromBcd(settings[1 + i * SLOT])?.takeIf { it < 60 } ?: return null
        val minutes = fromBcd(settings[2 + i * SLOT]) ?: return null
        val name = String(names[i], 1, names[i].size - 1, Charsets.US_ASCII).substringBefore('\u0000')
        WatchTimer(name, minutes * 60 + seconds).takeIf { it.seconds > 0 }
    }
    return TimerSet(timers, settings[0].toInt() and 0xFF)
}

/** One write per slot; unused ones get their usual name back. */
fun encodeTimerNames(set: TimerSet): List<ByteArray> {
    val names = set.asSent().timers.map { it.name }
    return List(TIMER_SLOTS) { i ->
        val name = names.getOrNull(i) ?: defaultName(i)
        byteArrayOf(Cls.TIMER_NAME.toByte(), (i + 1).toByte()) + name.toByteArray(Charsets.US_ASCII).copyOf(NAME_BYTES)
    }
}

/** Fills the slots of [settings], as read from the watch, from the top and clears the rest. */
fun encodeTimers(set: TimerSet, settings: ByteArray): ByteArray {
    val p = settings.copyOf()
    p[0] = set.repeat.toByte()
    repeat(TIMER_SLOTS) { i ->
        val seconds = set.timers.getOrNull(i)?.seconds ?: 0
        p[1 + i * SLOT] = toBcd(seconds % 60)
        p[2 + i * SLOT] = toBcd(seconds / 60)
    }
    return byteArrayOf(Cls.TIMERS.toByte()) + p
}

/** The one countdown of the MTG-B4000, in seconds. Its hands stand at 0:00 for a whole day. */
fun decodePlainTimer(payload: ByteArray): Int? =
    if (payload.size < 3) null else payload.take(3).fold(0) { total, b -> total * 60 + (b.toInt() and 0xFF) }.let { if (it == 0) DAY_S else it }

fun encodePlainTimer(seconds: Int, payload: ByteArray): ByteArray {
    val p = payload.copyOf()
    p[0] = (seconds / 3600 % 24).toByte()
    p[1] = (seconds / 60 % 60).toByte()
    p[2] = (seconds % 60).toByte()
    return byteArrayOf(Cls.TIMER.toByte()) + p
}

private fun toBcd(n: Int): Byte = (n / 10 * 16 + n % 10).toByte()

private fun fromBcd(b: Byte): Int? {
    val high = b.toInt() shr 4 and 0xF
    val low = b.toInt() and 0xF
    return if (high > 9 || low > 9) null else high * 10 + low
}
