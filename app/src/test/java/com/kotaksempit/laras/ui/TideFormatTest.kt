package com.kotaksempit.laras.ui

import com.kotaksempit.laras.protocol.TideSetting
import com.kotaksempit.laras.tide.Port
import com.kotaksempit.laras.tide.Ports
import com.kotaksempit.laras.tide.Turn
import com.kotaksempit.laras.tide.shippedPorts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class TideFormatTest {
    private val kelang = Port(10000, "Kelang", "Selangor", "Malaysia", 3.0, 101.0, "Asia/Kuala_Lumpur", null, "")
    private val ports = Ports(listOf(kelang))

    @Test fun titles() {
        assertEquals("not read yet", tideTitle(null, ports))
        assertEquals("kelang", tideTitle(TideSetting(4, 10000), ports))
        assertEquals("set by another app", tideTitle(TideSetting(4, 1974), ports))
        assertEquals("one of the watch's own ports", tideTitle(TideSetting(0, 10000), ports))
        assertEquals("your own point 2", tideTitle(TideSetting(2, 10000), ports))
        assertEquals("not known", tideTitle(TideSetting(9, 10000), ports))
    }

    @Test fun where() {
        assertEquals("selangor, malaysia", portWhere(kelang))
        assertEquals("malaysia", portWhere(kelang.copy(place = "")))
        assertEquals("singapore", portWhere(kelang.copy(place = "Singapore", country = "Singapore")))
    }

    @Test fun messages() {
        assertNull(tideMessage(null, connected = true, sending = false, busy = false))
        assertEquals(Message("sending kelang…", Sign.Going), tideMessage("kelang", connected = true, sending = true, busy = false))
        assertEquals(
            Message("the watch is busy. switch it to the time · trying kelang again", Sign.Going),
            tideMessage("kelang", connected = true, sending = true, busy = true),
        )
        assertEquals(Message("waiting for watch · kelang"), tideMessage("kelang", connected = false, sending = false, busy = false))
        assertEquals(
            Message("the watch did not take kelang · switch it to the time, then send again", Sign.Failed),
            tideMessage("kelang", connected = true, sending = false, busy = false),
        )
    }

    @Test fun arrivedOnceTheWatchShowsIt() {
        assertFalse(arrived(asked = null, waiting = null, shown = 10000)) // nothing sent from here
        assertFalse(arrived(asked = 10000, waiting = 10000, shown = 10001))
        assertFalse(arrived(asked = 10000, waiting = 10000, shown = 10000)) // not over yet
        assertFalse(arrived(asked = 10000, waiting = null, shown = 10001)) // called off
        assertTrue(arrived(asked = 10000, waiting = null, shown = 10000))
    }

    @Test fun distances() {
        assertEquals("under 1 km", distanceText(0.4, miles = false))
        assertEquals("38 km", distanceText(38.2, miles = false))
        assertEquals("1,234 km", distanceText(1234.4, miles = false))
    }

    private val kl = ZoneId.of("Asia/Kuala_Lumpur")
    private val now = Instant.parse("2026-12-23T12:00:00Z")

    private val night = Turn(false, Instant.parse("2026-12-23T15:50:20Z"), 122.6)
    private val morning = Turn(true, Instant.parse("2026-12-23T21:39:40Z"), 497.0)

    @Test fun turnTimes() {
        assertEquals("23:50", turnTime(night, kl, h24 = true))
        assertEquals("05:40", turnTime(morning, kl, h24 = true)) // to the nearest minute
        assertEquals("11:50", turnTime(night, kl, h24 = false))
        assertEquals("5:40", turnTime(morning, kl, h24 = false))
    }

    @Test fun turnDetails() {
        assertEquals("123 cm", turnDetail(night, now, kl, h24 = true, feet = false))
        assertEquals("497 cm · tomorrow", turnDetail(morning, now, kl, h24 = true, feet = false))
        assertEquals("0 cm", turnDetail(Turn(false, night.at, -0.3), now, kl, h24 = true, feet = false))
        assertEquals("pm · 123 cm", turnDetail(night, now, kl, h24 = false, feet = false))
        assertEquals("am · 497 cm · tomorrow", turnDetail(morning, now, kl, h24 = false, feet = false))
    }

    @Test fun clockTimes() {
        val sunrise = Instant.parse("2026-12-23T23:20:40Z")
        assertEquals("07:21", clockTime(sunrise, kl, h24 = true))
        assertEquals("7:21", clockTime(sunrise, kl, h24 = false))
        assertEquals("am", halfOfDay(sunrise, kl))
        val noon = Instant.parse("2026-12-24T03:59:40Z") // rounds up to 12:00
        assertEquals("12:00", clockTime(noon, kl, h24 = false))
        assertEquals("pm", halfOfDay(noon, kl))
        val midnight = Instant.parse("2026-12-23T16:05:00Z")
        assertEquals("00:05", clockTime(midnight, kl, h24 = true))
        assertEquals("12:05", clockTime(midnight, kl, h24 = false))
        assertEquals("am", halfOfDay(midnight, kl))
    }

    @Test fun portTime() {
        assertNull(portTimeHint(kelang, now, ZoneId.of("Asia/Singapore"), h24 = true)) // the same clock
        assertEquals("in local time, now 20:00", portTimeHint(kelang, now, ZoneId.of("Europe/Oslo"), h24 = true))
        assertEquals("in local time, now 8:00 pm", portTimeHint(kelang, now, ZoneId.of("Europe/Oslo"), h24 = false))
    }

    /** Many ports share a name and a place; the owner has to see which is which. */
    @Test fun everyPortCanBeToldApart() {
        val seen = shippedPorts.all.groupBy { it.name to portWhere(it, shippedPorts) }.filterValues { it.size > 1 }
        assertEquals(emptyList<String>(), seen.map { (k, v) -> "$k ${v.map { it.no }}" })
    }

    @Test fun placeOnlyInDetailWhereNeeded() {
        val a = kelang.copy(no = 1, lat = -1.23456, lon = 101.5)
        val b = kelang.copy(no = 2, lat = 1.5, lon = -101.25)
        val two = Ports(listOf(a, b, kelang.copy(no = 3, name = "Other")))
        assertEquals("selangor, malaysia · 1.235 s 101.500 e", portWhere(a, two))
        assertEquals("selangor, malaysia · 1.500 n 101.250 w", portWhere(b, two))
        assertEquals("selangor, malaysia", portWhere(two.find(3)!!, two))
    }

    private fun states(shown: Int?, waiting: Int?, sending: Boolean) = listOf(1, 2, 3).map { sendState(it, shown, waiting, sending) }

    @Test fun nothingElseCanBeSentWhileOneGoesOut() {
        assertEquals(listOf(SendState.There, SendState.Going, SendState.Blocked), states(shown = 1, waiting = 2, sending = true))
        assertEquals(listOf(SendState.Going, SendState.Blocked, SendState.Blocked), states(shown = null, waiting = 1, sending = true))
    }

    @Test fun otherwiseAnyCanBeSent() {
        assertEquals(listOf(SendState.There, SendState.Ready, SendState.Ready), states(shown = 1, waiting = null, sending = false))
        // Watch away, or it did not take it: the owner can pick another, or stay with what is there.
        assertEquals(listOf(SendState.Ready, SendState.Ready, SendState.Ready), states(shown = 1, waiting = 2, sending = false))
    }

    @Test fun tideInFeet() {
        assertEquals("4.0 ft", turnDetail(night, now, kl, h24 = true, feet = true)) // 123 cm
        assertEquals("16.3 ft · tomorrow", turnDetail(morning, now, kl, h24 = true, feet = true))
        assertEquals("0.0 ft", turnDetail(Turn(false, night.at, -0.3), now, kl, h24 = true, feet = true))
        assertEquals("-0.5 ft", turnDetail(Turn(false, night.at, -15.0), now, kl, h24 = true, feet = true))
    }

    @Test fun distancesInMiles() = assertEquals(listOf("under 1 mi", "24 mi"), listOf(1.5, 38.2).map { distanceText(it, miles = true) })
}
