package com.kotaksempit.laras.data

import com.kotaksempit.laras.protocol.StatusWindow
import com.kotaksempit.laras.protocol.WINDOW_S
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class StatusDaysTest {
    private val kl = ZoneId.of("Asia/Kuala_Lumpur")
    private val today = LocalDate.parse("2026-12-26")

    private fun data(vararg w: Pair<String, Int>) =
        StatusData(windows = w.associate { (from, power) -> Instant.parse(from).epochSecond / WINDOW_S to StatusWindow(18, 28, power) })

    @Test fun daysAreLocal() {
        // In Kuala Lumpur the windows are 0:00 to 8:00, 8:00 to 16:00 and 16:00 to 24:00.
        val data = data("2026-12-24T16:00:00Z" to 3, "2026-12-25T00:00:00Z" to 30, "2026-12-25T08:00:00Z" to 6, "2026-12-25T16:00:00Z" to 6)
        assertEquals(listOf(null, 13.0, 2.0), chargeDays(data, today, kl, 3).map { it.power })
        assertEquals(listOf("2026-12-24", "2026-12-25", "2026-12-26"), chargeDays(data, today, kl, 3).map { "${it.date}" })
        // In New York they go across midnight, and belong where most of them is.
        val york = ZoneId.of("America/New_York")
        assertEquals(listOf(11.0, 4.0), chargeDays(data, LocalDate.parse("2026-12-25"), york, 2).map { it.power })
    }

    @Test fun nothingKnownIsNotDarkness() {
        assertEquals(listOf(null, null), chargeDays(StatusData(), today, kl, 2).map { it.power })
        assertEquals(listOf(null, 0.0), chargeDays(data("2026-12-25T16:00:00Z" to 0), today, kl, 2).map { it.power })
    }

    @Test fun averageOfTheLastWeek() {
        assertEquals(Charging(null, 0), charging(StatusData(), today, kl))
        assertNull("a night says nothing", charging(data("2026-12-25T16:00:00Z" to 0, "2026-12-25T08:00:00Z" to 0), today, kl).average)
        assertEquals(Charging(12.0, 1), charging(data("2026-12-25T16:00:00Z" to 0, "2026-12-25T08:00:00Z" to 6, "2026-12-25T00:00:00Z" to 30), today, kl))
        val now = Instant.parse("2026-12-26T02:00:00Z")
        val long = StatusData(windows = statusHistory(now, kl, 30, power = { if (it < 7) 4 else 1000 }))
        assertEquals(Charging(4.0, 7), charging(long, today, kl))
        val first = StatusData(windows = statusHistory(now, kl, 5))
        assertEquals(Charging(5.0, 5), charging(first, today, kl))
        val gap = long.copy(windows = long.windows.filterKeys { windowDay(it, kl) !in today.minusDays(3)..today })
        assertEquals("not the first days again", Charging(4.0, 7), charging(gap, today, kl))
    }
}
