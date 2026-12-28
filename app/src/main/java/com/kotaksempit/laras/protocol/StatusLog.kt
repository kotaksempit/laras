package com.kotaksempit.laras.protocol

import java.time.Instant

const val STATUS_LOG_SIZE = 414
const val SLOT_S = 2 * 3600L
const val WINDOW_S = 8 * 3600L

private const val SLOTS = 24
private const val SLOT_SIZE = 14
private const val WINDOWS = 18
private const val BATTERIES = 356
private const val TEMPERATURES = 374
private const val POWERS = 392
private const val NONE = 0xFF
private const val NO_TEMPERATURE = 0x7F
private val EMPTY_SLOT = List(SLOT_SIZE) { if (it == 6) NO_TEMPERATURE else if (it < 8 && it != 4) NONE else 0 }

/** The least value found for a hand at which Casio's app suspects a magnet. */
private const val HAND_OFF = 5

/**
 * What the MTG-B4000 noted about itself. The log has no dates: the places are counted back from when it was read. Slots are
 * keyed by epoch seconds / [SLOT_S], windows by epoch seconds / [WINDOW_S]. Those without anything in them are left out.
 */
data class StatusLog(val slots: Map<Long, StatusSlot>, val windows: Map<Long, StatusWindow>)

/** Eight hours. [power] is what the solar cell made, in Casio's own unit. */
data class StatusWindow(val battery: Int?, val temperature: Int?, val power: Int?)

/** Two hours, in the 14 [bytes] of the watch, some of which are not understood yet. */
data class StatusSlot(val bytes: List<Int>) {
    val battery: Int? get() = bytes[5].takeIf { it != NONE }

    /** A radio time signal was received. */
    val radio: Boolean get() = bytes[10] and 3 != 0

    /** How many times the light was on or a sound was made. */
    val lightAndSound: Int get() = (bytes[13] and 0xF) + (bytes[13] shr 4)

    /** A hand was off its place, turned the wrong way (only known of the second hand), or its gear slipped. */
    val handTrouble: Boolean
        get() = bytes[11] and 0xF >= HAND_OFF || bytes[12] and 0xF >= HAND_OFF || bytes[11] and 0x30 != 0 || bytes[12] and 0x20 != 0

    /**
     * The same two hours from two readings: the watch empties its log with each, so either may know only a part. But a reading
     * may also be repeated, so counts are not added up.
     */
    operator fun plus(other: StatusSlot) = StatusSlot(
        bytes.zip(other.bytes).mapIndexed { i, (a, b) ->
            when (i) {
                in 0..3, 5, 6, 7 -> if (a == EMPTY_SLOT[i]) b else if (b == EMPTY_SLOT[i]) a else maxOf(a, b)
                8, 9, 10 -> a or b
                11, 12 -> maxOf(a and 0xF, b and 0xF) or ((a or b) and 0xF0)
                else -> maxOf(a and 0xF, b and 0xF) or maxOf(a and 0xF0, b and 0xF0)
            }
        },
    )
}

/** What the solar cell made, from the watch's [code] for it; null if there is none. */
fun solarPower(code: Int): Int? = when (code) {
    in 0..9 -> code
    in 10..19 -> (code - 9) * 10
    in 20..28 -> (code - 18) * 100
    else -> null
}

/** Decodes the log in [b], read [at] this moment. */
fun parseStatusLog(b: ByteArray, at: Instant): StatusLog {
    require(b.size == STATUS_LOG_SIZE) { "status: wrong length" }
    fun u8(i: Int) = b[i].toInt() and 0xFF
    val slot = Math.floorDiv(at.epochSecond, SLOT_S)
    val window = Math.floorDiv(at.epochSecond, WINDOW_S) - 1 // the last that is over
    return StatusLog(
        (0 until SLOTS).associate { k -> slot - k to StatusSlot(List(SLOT_SIZE) { u8(k * SLOT_SIZE + it) }) }.filterValues { it.bytes != EMPTY_SLOT },
        (0 until WINDOWS).associate { k ->
            window - k to StatusWindow(
                u8(BATTERIES + k).takeIf { it != NONE }, b[TEMPERATURES + k].toInt().takeIf { it != NO_TEMPERATURE }, solarPower(u8(POWERS + k)),
            )
        }.filterValues { it != StatusWindow(null, null, null) },
    )
}
