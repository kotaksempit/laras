package com.kotaksempit.laras.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class StepDaysTest {
    private val kl = ZoneId.of("Asia/Kuala_Lumpur")
    private val today = LocalDate.parse("2026-12-23")

    private fun at(time: String) = Instant.parse(time).epochSecond / 3600

    @Test fun unplacedIsTheRest() {
        val hours = mapOf(at("2026-12-23T01:00:00Z") to 100)
        val short = stepDays(StepData(hours, mapOf(today to 404)), today, kl).single()
        assertEquals(404, short.total)
        assertEquals(304, short.unplaced)
        assertEquals(100, short.hours[9])
        val over = stepDays(StepData(hours, mapOf(today to 60)), today, kl).single()
        assertEquals(100, over.total)
        assertEquals(0, over.unplaced)
    }

    @Test fun todayWithoutDataIsZero() {
        val days = stepDays(StepData(totals = mapOf(today.minusDays(1) to 5000)), today, kl)
        assertEquals(listOf(today to 0, today.minusDays(1) to 5000), days.map { it.date to it.total })
        assertEquals(List(24) { 0 }, days[0].hours)
    }

    @Test fun zoneChangeMovesHours() {
        val data = StepData(mapOf(at("2026-12-22T16:00:00Z") to 70))
        assertEquals(70, stepDays(data, today, kl)[0].hours[0])
        assertEquals(70, stepDays(data, LocalDate.parse("2026-12-22"), ZoneId.of("UTC"))[0].hours[16])
    }

    @Test fun twentyFiveHourDay() {
        val data = StepData(mapOf(at("2026-10-25T00:00:00Z") to 10, at("2026-10-25T01:00:00Z") to 20))
        val day = stepDays(data, LocalDate.parse("2026-10-25"), ZoneId.of("Europe/London"))[0]
        assertEquals(24, day.hours.size)
        assertEquals(30, day.hours[1])
        assertEquals(30, day.total)
    }

    @Test fun everyDayWithStepsNewestFirst() {
        val old = LocalDate.parse("2024-02-29")
        val data = StepData(
            mapOf(at("2026-11-01T03:00:00Z") to 9),
            mapOf(old to 1, today.minusDays(31) to 1, today.minusDays(2) to 0, today.minusDays(1) to 1),
        )
        val days = listOf(today, today.minusDays(1), today.minusDays(31), LocalDate.parse("2026-11-01"), old)
        assertEquals(days, stepDays(data, today, kl).map { it.date })
    }

    @Test fun daysStillToComeAreNotShown() { // the phone's clock was ahead, or it travelled west
        assertEquals(listOf(today), stepDays(StepData(totals = mapOf(today.plusDays(1) to 5)), today, kl).map { it.date })
    }
}
