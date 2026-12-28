package com.kotaksempit.laras.tide

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Times from the US Naval Observatory, aa.usno.navy.mil. */
class SunMoonTest {
    private fun sun(lat: Double, lon: Double, zone: String, day: String, rise: String, set: String) {
        val s = sunTimes(lat, lon, LocalDate.parse(day), ZoneId.of(zone))!!
        fun near(expected: String, at: Instant) {
            val local = at.atZone(ZoneId.of(zone))
            assertEquals(LocalDate.parse(day), local.toLocalDate())
            val off = Duration.between(LocalTime.parse(expected), local.toLocalTime()).seconds
            assertTrue("$zone $day: $expected, but was ${local.toLocalTime()}", abs(off) <= 60)
        }
        near(rise, s.rise)
        near(set, s.set)
    }

    @Test fun nearTheEquator() = sun(1.29, 103.85, "Asia/Singapore", "2026-12-24", "07:02", "19:06")

    @Test fun southWithSummerTime() = sun(-33.86, 151.21, "Australia/Sydney", "2026-12-24", "05:42", "20:07")

    @Test fun equinox() = sun(-33.86, 151.21, "Australia/Sydney", "2027-03-20", "06:58", "19:07")

    @Test fun westOfGreenwich() = sun(21.31, -157.86, "Pacific/Honolulu", "2026-06-21", "05:50", "19:16")

    @Test fun farNorthInWinter() = sun(60.39, 5.32, "Europe/Oslo", "2026-12-24", "09:46", "15:31")

    @Test fun farNorthInSummer() = sun(60.39, 5.32, "Europe/Oslo", "2026-06-21", "04:10", "23:11")

    @Test fun noSunriseInThePolarNight() = assertNull(sunTimes(69.65, 18.96, LocalDate.of(2026, 12, 24), ZoneId.of("Europe/Oslo")))

    @Test fun noSunsetInThePolarSummer() = assertNull(sunTimes(69.65, 18.96, LocalDate.of(2026, 6, 21), ZoneId.of("Europe/Oslo")))

    private fun age(at: String) = moonAge(Instant.parse(at))

    @Test fun ageCountsFromTheNewMoon() {
        for (new in listOf("2026-01-18T19:52:00Z", "2026-06-15T02:54:00Z", "2026-12-09T00:52:00Z", "2030-01-04T02:49:00Z", "2030-06-30T21:34:00Z", "2030-12-24T17:32:00Z")) {
            val t = Instant.parse(new)
            assertEquals(new, 0.0, moonAge(t.plusSeconds(600)), 0.02)
            assertEquals(new, 1.0, moonAge(t.plusSeconds(86_400)), 0.01)
            assertTrue(new, moonAge(t.minusSeconds(600)) > 29.0)
        }
    }

    @Test fun fullMoonInDecember() {
        assertEquals(15.03, age("2026-12-24T01:28:00Z"), 0.01)
        assertEquals(MoonPhase.Full, moonPhase(age("2026-12-24T01:28:00Z")))
    }

    /** The table in Casio's manual for module 3482. */
    @Test fun phasesAsOnTheWatch() {
        fun check(from: Double, to: Double, phase: MoonPhase) {
            assertEquals("$from", phase, moonPhase(from))
            assertEquals("$to", phase, moonPhase(to))
        }
        check(0.0, 0.9, MoonPhase.New)
        check(1.0, 6.4, MoonPhase.WaxingCrescent)
        check(6.5, 8.3, MoonPhase.FirstQuarter)
        check(8.4, 13.8, MoonPhase.WaxingGibbous)
        check(13.9, 15.7, MoonPhase.Full)
        check(15.8, 21.2, MoonPhase.WaningGibbous)
        check(21.3, 23.1, MoonPhase.LastQuarter)
        check(23.2, 28.6, MoonPhase.WaningCrescent)
        check(28.7, 29.8, MoonPhase.New)
    }
}
