package com.kotaksempit.laras.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One local day. [hours] has 24 entries, by local hour; an hour that a clock change repeats holds both. */
data class DaySteps(val date: LocalDate, val total: Int, val hours: List<Int>) {
    /** Steps we know of but cannot place in an hour, e.g. those of the hour under way. */
    val unplaced: Int get() = total - hours.sum()
}

/** Today first, even without steps, then all days before it that have some. */
fun stepDays(data: StepData, today: LocalDate, zone: ZoneId): List<DaySteps> {
    val hours = mutableMapOf<LocalDate, IntArray>()
    data.hours.forEach { (hour, n) ->
        val local = Instant.ofEpochSecond(hour * 3600).atZone(zone)
        hours.getOrPut(local.toLocalDate()) { IntArray(24) }[local.hour] += n
    }
    return (hours.keys + data.totals.keys + today).filter { it <= today }.sortedDescending().mapNotNull { date ->
        val counts = hours[date]?.toList() ?: List(24) { 0 }
        val total = maxOf(data.totals[date] ?: 0, counts.sum())
        if (total > 0 || date == today) DaySteps(date, total, counts) else null
    }
}
