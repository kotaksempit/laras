package com.kotaksempit.laras.data

import com.kotaksempit.laras.protocol.BatteryScale
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Of this many days something has to be known before anything is said, as in Casio's app. */
const val CHECK_DAYS = 30

/** Among this many: a few may be missing, or one lost day would start it all over. */
private const val CHECK_SPAN = 35L

/** From Casio's app: this much power should do, and this often the light may be used. */
private const val GOOD_POWER = 3.0
private const val MUCH_USE = 120

enum class Finding {
    Ok,

    /** The battery is low and was not some days ago. */
    Charge,

    /** Low for long, though there was light and little use. */
    WornBattery,

    /** Low for long, and hardly any power is made. */
    WornCell,

    /** The hands were off lately, as near a magnet. */
    Magnet,

    /** They have been for longer than that. */
    HandsStuck,
}

@Serializable
data class SelfCheck(val atMs: Long, val battery: Finding, val solar: Finding, val hands: Finding) {
    /** What to say first. */
    val worst: Finding get() = listOf(battery, solar, hands).maxBy { it.ordinal }
}

/** Of how many days something is known, up to [CHECK_DAYS]. Today does not count yet. */
fun checkDays(data: StatusData, today: LocalDate, zone: ZoneId): Int =
    data.windows.entries.filter { it.value.power != null }.map { windowDay(it.key, zone) }
        .distinct().count { it < today && it >= today.minusDays(CHECK_SPAN) }.coerceAtMost(CHECK_DAYS)

/**
 * Judges the watch by what it noted, with the rules of Casio's app; null while it is too early. The watch itself does not
 * test anything. Casio's app remembers what it warned of 30 days ago; here that is seen from the history itself.
 */
fun selfCheck(data: StatusData, at: Instant, zone: ZoneId, scale: BatteryScale): SelfCheck? {
    val today = at.atZone(zone).toLocalDate()
    if (checkDays(data, today, zone) < CHECK_DAYS) return null
    val since = today.minusDays(CHECK_DAYS.toLong())
    val slots = data.slots.filterKeys { slotDay(it, zone) in since..today }
    val windows = data.windows.filterKeys { windowDay(it, zone) in since..today }

    fun lowest(level: Int): Boolean? = scale.bars(level)?.let { it == 1 }
    val levels = (slots.values.mapNotNull { it.battery } + windows.values.mapNotNull { it.battery }).mapNotNull(::lowest)
    val now = (slots.toSortedMap().values.mapNotNull { it.battery }.lastOrNull { lowest(it) != null }
        ?: windows.toSortedMap().values.mapNotNull { it.battery }.lastOrNull { lowest(it) != null })?.let(::lowest) ?: false
    val before = levels.any { !it } // it was better some days ago
    val light = windows.values.mapNotNull { it.power }.average() >= GOOD_POWER
    val used = slots.values.sumOf { it.lightAndSound } >= MUCH_USE

    val trouble = data.slots.filterValues { it.handTrouble }.keys.map { slotDay(it, zone) }
    return SelfCheck(
        at.toEpochMilli(),
        battery = if (!now) Finding.Ok else if (!before && light && !used) Finding.WornBattery else Finding.Charge,
        solar = if (!now || light) Finding.Ok else if (before) Finding.Charge else Finding.WornCell,
        hands = when {
            trouble.none { it in since..today } -> Finding.Ok
            trouble.any { it < since && it >= since.minusDays(CHECK_DAYS.toLong()) } -> Finding.HandsStuck
            else -> Finding.Magnet
        },
    )
}
