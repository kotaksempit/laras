package com.kotaksempit.laras.protocol

import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.experimental.inv

private const val HEADER = 18
private const val STEPS_BLOCK = 0x04
private const val CALORIES_BLOCK = 0x05
private const val NONE_U16 = 0xFFFE
private const val NONE_U32 = 0xFFFF_FFFEL
private const val MAX_HOUR = 20_000
private const val MAX_TOTAL = 200_000

/**
 * What the watch counted, from one transfer. Hourly counts are keyed by UTC epoch hour (epoch seconds / 3600);
 * hours without any are left out. The wearer's profile, which is part of the transfer, is not.
 */
data class StepRecord(
    val time: Instant,
    /** Steps so far on the day of [time], or null if the watch has none. */
    val total: Int?,
    val calories: Int?,
    val hours: Map<Long, Int>,
    val hourCalories: Map<Long, Int>,
    /** Kinds and sizes of parts we could not read, or null if there were none. Such a record must stay on the watch. */
    val unread: String? = null,
)

/**
 * Decodes the category `11` record in [raw], as received (every byte inverted). Throws
 * [IllegalArgumentException] if anything about it is wrong; the message never contains its contents.
 */
fun parseSteps(raw: ByteArray, now: Instant): StepRecord {
    require(raw.size >= HEADER) { "steps: record too short" }
    val b = ByteArray(raw.size) { raw[it].inv() }
    fun u8(i: Int) = b[i].toInt() and 0xFF
    fun u16(i: Int) = u8(i) or (u8(i + 1) shl 8)
    require(u16(0) == b.size - 2) { "steps: wrong length" }

    val time = try {
        LocalDateTime.of(2000 + u8(2), u8(3), u8(4), u8(5), u8(6)).toInstant(ZoneOffset.UTC)
    } catch (_: DateTimeException) {
        throw IllegalArgumentException("steps: bad date")
    }
    require(Duration.between(time, now).abs() <= Duration.ofDays(1)) { "steps: date too far from the phone's" }

    val total = (u16(7).toLong() or (u16(9).toLong() shl 16)).takeIf { it != NONE_U32 }
    require(total == null || total <= MAX_TOTAL) { "steps: impossible total" }

    val hours = mutableMapOf<Long, Int>()
    val hourCalories = mutableMapOf<Long, Int>()
    val unread = mutableListOf<String>()
    if (u8(17) != 0) {
        if (b.size > HEADER) unread += "flag ${u8(17)}, ${b.size - HEADER} bytes"
    } else {
        val current = time.epochSecond / 3600
        val nextHour = mutableMapOf(STEPS_BLOCK to current - 1, CALORIES_BLOCK to current - 1)
        var at = HEADER
        while (at < b.size) {
            require(at + 3 <= b.size) { "steps: cut-off block" }
            val type = u8(at)
            val start = at + 3
            at = start + u16(at + 1)
            require(at <= b.size) { "steps: cut-off block" }
            var hour = nextHour[type]
            if (hour == null) {
                unread += "block $type, ${at - start} bytes"
                continue
            }
            require((at - start) % 2 == 0) { "steps: odd block" }
            for (i in start until at step 2) {
                val n = u16(i).takeIf { it != NONE_U16 } ?: 0
                require(type != STEPS_BLOCK || n <= MAX_HOUR) { "steps: impossible hour" }
                if (n > 0) (if (type == STEPS_BLOCK) hours else hourCalories)[hour] = n
                hour--
            }
            nextHour[type] = hour
        }
    }
    return StepRecord(time, total?.toInt(), u16(11).takeIf { it != NONE_U16 }, hours, hourCalories, unread.joinToString().ifEmpty { null })
}
