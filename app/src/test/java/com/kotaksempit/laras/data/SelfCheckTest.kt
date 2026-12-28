package com.kotaksempit.laras.data

import com.kotaksempit.laras.protocol.SLOT_S
import com.kotaksempit.laras.protocol.StatusSlot
import com.kotaksempit.laras.protocol.StatusWindow
import com.kotaksempit.laras.protocol.WINDOW_S
import com.kotaksempit.laras.protocol.WatchModel
import com.kotaksempit.laras.protocol.parseStatusLog
import com.kotaksempit.laras.protocol.statusLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** All windows of the [days] before the day of [at], the last day being day 1. */
fun statusHistory(at: Instant, zone: ZoneId, days: Int, battery: (Int) -> Int = { 18 }, power: (Int) -> Int = { 5 }): Map<Long, StatusWindow> {
    val today = at.atZone(zone).toLocalDate()
    val last = at.epochSecond / WINDOW_S
    return (last - 3L * (days + 2)..last).associateWith { (today.toEpochDay() - windowDay(it, zone).toEpochDay()).toInt() }
        .filterValues { it in 1..days }.mapValues { (_, day) -> StatusWindow(battery(day), 28, power(day)) }
}

class SelfCheckTest {
    private val kl = ZoneId.of("Asia/Kuala_Lumpur")
    private val now = Instant.parse("2026-12-26T02:00:00Z") // 10:00 local
    private val today = LocalDate.parse("2026-12-26")
    private val scale = WatchModel.MTG_B4000.battery!!

    private fun slot(daysAgo: Long, vararg set: Pair<Int, Int>): Pair<Long, StatusSlot> {
        val at = now.minusSeconds(daysAgo * 86_400)
        return at.epochSecond / SLOT_S to parseStatusLog(statusLog(*set), at).slots.values.single()
    }

    private fun found(data: StatusData) = selfCheck(data, now, kl, scale)!!.run { listOf(battery, solar, hands) }

    private fun found(vararg slots: Pair<Long, StatusSlot>, battery: (Int) -> Int = { 18 }, power: (Int) -> Int = { 5 }) =
        found(StatusData(mapOf(*slots), statusHistory(now, kl, 60, battery, power)))

    @Test fun tooEarly() {
        val days = listOf(0, 1, 29, 30, 60).map { StatusData(windows = statusHistory(now, kl, it)) }
        assertEquals(listOf(0, 1, 29, 30, 30), days.map { checkDays(it, today, kl) })
        assertNull(selfCheck(days[2], now, kl, scale))
        assertEquals(Finding.Ok, selfCheck(days[3], now, kl, scale)!!.worst)
    }

    @Test fun aLostDayDoesNotStartItOver() {
        val all = StatusData(windows = statusHistory(now, kl, 60))
        fun without(days: IntRange) = all.copy(windows = all.windows.filterKeys { (today.toEpochDay() - windowDay(it, kl).toEpochDay()).toInt() !in days })
        assertEquals(30, checkDays(without(3..7), today, kl))
        assertEquals(29, checkDays(without(3..8), today, kl))
    }

    @Test fun allIsWell() = assertEquals(List(3) { Finding.Ok }, found(battery = { 17 }, power = { 0 })) // two bars will do

    @Test fun lowSinceAFewDays() {
        assertEquals(listOf(Finding.Charge, Finding.Charge, Finding.Ok), found(battery = { if (it < 4) 15 else 18 }, power = { 0 }))
        assertEquals(listOf(Finding.Charge, Finding.Ok, Finding.Ok), found(battery = { if (it < 4) 15 else 18 }))
    }

    @Test fun lowForLong() {
        assertEquals(listOf(Finding.WornBattery, Finding.Ok, Finding.Ok), found(battery = { 15 }))
        assertEquals(listOf(Finding.Charge, Finding.WornCell, Finding.Ok), found(battery = { 15 }, power = { 2 }))
        val busy = (1L..9).map { slot(it, 13 to 0x77) }.toTypedArray()
        assertEquals("the light was on all the time", Finding.Charge, found(*busy, battery = { 15 })[0])
    }

    @Test fun theLatestLevelCounts() {
        assertEquals("charged today", Finding.Ok, found(slot(0, 5 to 19), battery = { 15 })[0])
        assertEquals("a level that means nothing", Finding.Charge, found(slot(0, 5 to 16), battery = { if (it < 4) 15 else 18 })[0])
    }

    @Test fun hands() {
        fun hands(vararg daysAgo: Long) = found(*daysAgo.map { slot(it, 11 to 6) }.toTypedArray())[2]
        assertEquals(Finding.Magnet, hands(3))
        assertEquals("long over", Finding.Ok, hands(40))
        assertEquals("still", Finding.HandsStuck, hands(3, 40))
        assertEquals("another time", Finding.Magnet, hands(3, 90))
    }

    @Test fun theWorstFirst() = assertEquals(Finding.Magnet, SelfCheck(0, Finding.Charge, Finding.Ok, Finding.Magnet).worst)
}
