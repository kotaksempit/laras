package com.kotaksempit.laras.tide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.math.abs

class TideCurveTest {
    private fun port(name: String) = shippedPorts.all.first { it.name == name }
    private fun at(s: String): Instant = ZonedDateTime.parse(s).toInstant()

    /** The watch gives minutes and centimetres; it works with the same constants. */
    private fun assertShown(time: String, cm: Double, t: Turn?) {
        val minutes = Duration.between(at(time), t!!.at).toSeconds() / 60.0
        assertEquals("minutes from $time", 0.0, minutes, 3.0)
        assertEquals(cm, t.heightCm, 3.0)
    }

    @Test fun kelangAsTheWatchShowedIt() {
        val c = TideCurve(port("Kelang"), at("2026-12-23T19:30:00+08:00"))
        assertShown("2026-12-23T23:50:00+08:00", 125.0, c.next(high = false))
        assertShown("2026-12-24T05:39:00+08:00", 497.0, c.next(high = true))
    }

    @Test fun sydneyAsTheWatchShowedIt() {
        val c = TideCurve(port("Sydney Fort Denison"), at("2026-12-23T19:40:00+08:00"))
        assertShown("2026-12-24T02:24:00+11:00", 31.0, c.next(high = false))
        assertShown("2026-12-24T09:00:00+11:00", 196.0, c.next(high = true))
    }

    @Test fun nextTurnIsAfterNow() {
        val low = TideCurve(port("Kelang"), at("2026-12-23T19:30:00+08:00")).next(high = false)!!
        val later = TideCurve(port("Kelang"), low.at.plusSeconds(60)).next(high = false)!!
        assertTrue(Duration.between(low.at, later.at).toHours() in 10..14)
    }

    @Test fun everyPortCanBeWorkedOut() {
        val now = at("2026-12-23T12:00:00Z")
        for (p in shippedPorts.all) {
            val c = TideCurve(p, now)
            val high = c.next(high = true)
            val low = c.next(high = false)
            assertNotNull(p.name, high)
            assertNotNull(p.name, low)
            assertTrue(p.name, high!!.at > now && low!!.at > now)
            // The parts together cannot reach further than this; 1.6 for the moon's 18.6 years.
            assertTrue(p.name, abs(c.heightCm(now) - p.meanLevelCm()) <= 1.6 * p.tides().values.sumOf { it.heightCm })
        }
    }

    @Test fun noTideNoTurns() {
        val flat = Port(1, "X", "", "", 0.0, 0.0, "Etc/UTC", 50.0, "M2 0.0 0.0")
        val c = TideCurve(flat, Instant.EPOCH)
        assertNull(c.next(high = true))
        assertNull(c.next(high = false))
    }

    @Test fun dayInTheTimeOfThePort() {
        val now = at("2026-12-23T19:58:00+08:00")
        val day = tideDay(port("Kelang"), now)
        assertEquals(LocalDate.of(2026, 12, 23), day.date)
        assertEquals(48, day.levels.size)
        assertEquals(39, day.now) // 19:30 to 20:00
        val c = TideCurve(port("Kelang"), now)
        assertEquals(c.heightCm(at("2026-12-23T00:15:00+08:00")), day.levels[0], 0.5)
        assertEquals(c.heightCm(at("2026-12-23T23:45:00+08:00")), day.levels[47], 0.5)
        assertEquals(LocalDate.of(2026, 12, 24), tideDay(port("Sydney Fort Denison"), at("2026-12-23T22:00:00+08:00")).date)
    }

    @Test fun dayWithAnHourMissing() {
        val day = tideDay(port("Sydney Fort Denison"), at("2026-10-04T12:00:00+11:00"))
        assertEquals(48, day.levels.size)
        assertEquals(24, day.now)
    }

    @Test fun barsShowTheShapeWhateverTheZero() {
        assertEquals(listOf(0.2, 0.6, 1.0), barHeights(listOf(-100.0, 0.0, 100.0)).map { Math.round(it * 10) / 10.0 })
        assertEquals(listOf(0.2, 0.2), barHeights(listOf(5.0, 5.0)))
    }
}
