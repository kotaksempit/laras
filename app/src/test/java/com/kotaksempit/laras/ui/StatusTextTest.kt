package com.kotaksempit.laras.ui

import com.kotaksempit.laras.data.Charging
import com.kotaksempit.laras.data.Finding
import com.kotaksempit.laras.data.SelfCheck
import com.kotaksempit.laras.data.StatusData
import com.kotaksempit.laras.protocol.SLOT_S
import com.kotaksempit.laras.protocol.parseStatusLog
import com.kotaksempit.laras.protocol.statusLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class StatusTextTest {
    private val kl = ZoneId.of("Asia/Kuala_Lumpur")
    private val today = LocalDate.parse("2026-12-26")

    /** 12.6 % is where the green line is in Casio's app. */
    @Test fun heights() {
        listOf(-1.0 to 0f, 0.0 to 0f, 1.8 to 0.126f, 10.0 to 0.7f, 31.6228 to 0.85f, 100.0 to 1f, 1000.0 to 1f)
            .forEach { (power, high) -> assertEquals("$power", high, powerHeight(power), 0.0001f) }
    }

    @Test fun charging() {
        fun text(average: Double?, days: Int) = Charging(average, days).let { "${chargingTitle(it, 1.8)}, ${chargingNote(it, read = true)}" }
        assertEquals("enough light, charging · average of the last 7 days", text(1.8, 7))
        assertEquals("too little light, charging · only 1 day so far", text(1.7, 1))
        assertEquals("too little light, charging · only 6 days so far", text(0.0, 6))
        assertEquals("no days yet, charging · the first day is not over yet", text(null, 0))
        assertEquals("charging · read the next time the watch connects", chargingNote(Charging(null, 0), read = false))
    }

    @Test fun times() {
        fun at(s: String, h24: Boolean = false) = whenText(Instant.parse(s).atZone(kl), today, h24)
        assertEquals("today 1:54 am", at("2026-12-25T17:54:00Z"))
        assertEquals("fri 25 dec · 7:30 am", at("2026-12-24T23:30:00Z"))
        assertEquals("today 01:54", at("2026-12-25T17:54:00Z", h24 = true))
    }

    @Test fun radio() {
        fun signal(at: String) = Instant.parse(at).let { parseStatusLog(statusLog(10 to 1), it).slots }
        assertNull(radioText(StatusData(), today, kl, false))
        val both = StatusData(signal("2026-12-24T19:30:00Z") + signal("2026-12-25T19:30:00Z"))
        assertEquals("today" to "last time correction, 2:00 am to 4:00 am", radioText(both, today, kl, false))
        assertEquals("sat 26 dec" to "last time correction, 02:00 to 04:00", radioText(both, today.plusDays(1), kl, true))
        assertEquals(0L, both.slots.keys.max() * SLOT_S % 7200)
    }

    @Test fun findings() {
        fun check(f: Finding) = SelfCheck(0, Finding.Ok, Finding.Ok, f)
        assertEquals(listOf("ok", "charge it", "see more", "see more", "see more", "see more"), Finding.entries.map { checkShort(check(it)) })
        assertEquals("no problems found" to "ok", checkTitle(check(Finding.Ok)) to checkLine(check(Finding.Ok)))
        assertEquals("the titles differ", 6, Finding.entries.map { checkTitle(check(it)) }.toSet().size)
        assertEquals("1 of 30 days so far", tooEarlyNote(1))
    }
}
