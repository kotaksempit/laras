package com.kotaksempit.laras.ui

import com.kotaksempit.laras.protocol.WatchModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId
import java.time.LocalDate
import java.time.Instant

class FormatTest {
    @Test fun alarmMenuLabels() {
        assertEquals("alarm", alarmMenuLabel(WatchModel.MTG_B4000))
        assertEquals("alarms", alarmMenuLabel(WatchModel.GBX_100))
    }

    @Test fun digitsInGroups() {
        assertEquals(listOf("0", "999", "6,482", "1,234,567"), listOf(0, 999, 6482, 1234567).map(::groupDigits))
    }

    @Test fun dayLabels() = assertEquals("mon 21 dec", dayLabel(LocalDate.parse("2026-12-21")))

    @Test fun daysAYearAgoOrMoreHaveTheirYear() {
        val today = LocalDate.parse("2026-12-24")
        assertEquals("fri 26 dec", dayLabel(LocalDate.parse("2025-12-26"), today))
        assertEquals("wed 24 dec 2025", dayLabel(LocalDate.parse("2025-12-24"), today))
    }

    @Test fun updatedToday() {
        val kl = ZoneId.of("Asia/Kuala_Lumpur")
        val read = Instant.parse("2026-12-22T06:05:00Z").toEpochMilli()
        assertEquals("updated 14:05", updatedLine(read, LocalDate.parse("2026-12-22"), kl, h24 = true))
        assertEquals("updated tue 22 dec 14:05", updatedLine(read, LocalDate.parse("2026-12-23"), kl, h24 = true))
    }

    @Test fun timesFollowTheClock() {
        val kl = ZoneId.of("Asia/Kuala_Lumpur")
        val read = Instant.parse("2026-12-22T06:05:00Z")
        assertEquals("14:05", timeText(read.atZone(kl), h24 = true))
        assertEquals("2:05 pm", timeText(read.atZone(kl), h24 = false))
        assertEquals("updated 2:05 pm", updatedLine(read.toEpochMilli(), LocalDate.parse("2026-12-22"), kl, h24 = false))
        assertEquals(listOf("07:05" to "", "00:30" to ""), listOf(7 to 5, 0 to 30).map { (h, m) -> alarmTime(h, m, h24 = true) })
        assertEquals(listOf("7:05" to "am", "12:30" to "am", "12:00" to "pm"), listOf(7 to 5, 0 to 30, 12 to 0).map { (h, m) -> alarmTime(h, m, h24 = false) })
    }

    @Test fun readsATypedAlarm() {
        assertEquals(5 to 35, parseAlarm("05", "35", pm = null))
        assertEquals(0 to 0, parseAlarm("0", "0", pm = null))
        assertEquals(23 to 59, parseAlarm("23", "59", pm = null))
        assertNull(parseAlarm("24", "00", pm = null))
        assertNull(parseAlarm("10", "60", pm = null))
    }

    @Test fun readsATypedAlarmWithItsHalfOfTheDay() {
        assertEquals(5 to 35, parseAlarm("5", "35", pm = false))
        assertEquals(17 to 35, parseAlarm("5", "35", pm = true))
        assertEquals(0 to 5, parseAlarm("12", "05", pm = false))
        assertEquals(12 to 5, parseAlarm("12", "05", pm = true))
        assertNull(parseAlarm("0", "05", pm = false))
        assertNull(parseAlarm("13", "05", pm = true))
    }

    /** Or an alarm would go to midnight by accident. */
    @Test fun aTypedAlarmNeedsBothNumbers() {
        assertNull(parseAlarm("", "35", pm = null))
        assertNull(parseAlarm("05", "", pm = null))
    }
}
