package com.kotaksempit.laras.data

import com.kotaksempit.laras.protocol.SLOT_S
import com.kotaksempit.laras.protocol.WINDOW_S
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private const val WINDOWS_A_DAY = 3
private const val RECENT_DAYS = 7

/** What light gave the watch on one local day, on average; null if nothing is known of it. That of today grows. */
data class ChargeDay(val date: LocalDate, val power: Double?)

/** The [average] of the last week; null until a day's worth is known. [days] is how many it is from: 7, or fewer in the first week. */
data class Charging(val average: Double?, val days: Int)

/** The local day in which most of a window lies. */
fun windowDay(window: Long, zone: ZoneId): LocalDate = Instant.ofEpochSecond(window * WINDOW_S + WINDOW_S / 2).atZone(zone).toLocalDate()

fun slotDay(slot: Long, zone: ZoneId): LocalDate = Instant.ofEpochSecond(slot * SLOT_S + SLOT_S / 2).atZone(zone).toLocalDate()

private fun StatusData.powers(zone: ZoneId): Map<LocalDate, List<Int>> =
    windows.entries.mapNotNull { (k, w) -> w.power?.let { windowDay(k, zone) to it } }.groupBy({ it.first }, { it.second })

/** The last [count] days, today last. */
fun chargeDays(data: StatusData, today: LocalDate, zone: ZoneId, count: Int): List<ChargeDay> {
    val powers = data.powers(zone)
    return List(count) { i ->
        val date = today.minusDays(count - 1L - i)
        ChargeDay(date, powers[date]?.let { it.sum().toDouble() / WINDOWS_A_DAY })
    }
}

fun charging(data: StatusData, today: LocalDate, zone: ZoneId): Charging {
    val powers = data.powers(zone)
    val before = today.minusDays(RECENT_DAYS.toLong())
    val known = powers.filterKeys { it > before && it <= today }.values.flatten()
    // The week is over once something is known from before it; what is missing in it was lost.
    val days = (known.size / WINDOWS_A_DAY).let { if (it > 0 && powers.keys.any { day -> day <= before }) RECENT_DAYS else it }
    return Charging(if (days == 0) null else known.average(), days)
}
