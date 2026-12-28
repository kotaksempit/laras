package com.kotaksempit.laras.zone

import com.kotaksempit.laras.hex
import com.kotaksempit.laras.protocol.DstWatchState
import com.kotaksempit.laras.protocol.SummerTime.Auto
import com.kotaksempit.laras.protocol.SummerTime.Off
import com.kotaksempit.laras.protocol.SummerTime.On
import com.kotaksempit.laras.protocol.ZoneEdits
import com.kotaksempit.laras.protocol.Zones
import com.kotaksempit.laras.toHex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** Kuala Lumpur at home and Zurich in the world, as recorded from Casio's app and the owner's MTG-B4000 on 2026-12-25. */
class TwoDialsTest {
    private val kl = ZoneId.of("Asia/Kuala_Lumpur")
    private val zurich = ZoneId.of("Europe/Zurich")
    private val now = Instant.parse("2026-12-25T13:51:12Z")
    private val july = Instant.parse("2026-07-01T12:00:00Z")
    private val held = mapOf(0 to hex("00 45 76 20 04 00"), 1 to hex("01 35 01 04 04 02"))
    private val rest = " FF".repeat(6)

    private val normal = watch("06 06 45 76 35 01")
    private val swapped = watch("06 06 35 01 45 76")
    private val known = Zones(home = 30277, world = 309)

    private fun watch(bytes: String) = DstWatchState.decode(hex("00 01 $bytes$rest"))

    private fun plan(
        watch: DstWatchState = normal, worldOnMain: Boolean = false, edits: ZoneEdits = ZoneEdits(), at: Instant = now, zone: ZoneId = kl,
    ) = planZoneSync(at, zone, watch, held, testTables, worldOnMain = worldOnMain, edits = edits)

    private fun ZonePlan.start() = writes[0].toHex().removePrefix("1D 00 01 ").removeSuffix(rest)

    @Test fun summerTimeAsCasioWroteIt() {
        assertEquals("01 06 45 76 35 01", plan(edits = ZoneEdits(homeSummer = On)).start())
        assertEquals("00 06 45 76 35 01", plan(watch("01 06 45 76 35 01"), edits = ZoneEdits(homeSummer = Off)).start())
        assertEquals("06 06 45 76 35 01", plan(watch("00 06 45 76 35 01"), edits = ZoneEdits(homeSummer = Auto)).start())
        assertEquals("06 01 45 76 35 01", plan(edits = ZoneEdits(worldSummer = On)).start())
        assertEquals("06 06 45 76 35 01", plan(watch("06 01 45 76 35 01"), edits = ZoneEdits(worldSummer = Auto)).start())
    }

    @Test fun swapAsCasioWroteIt() {
        val p = plan(edits = ZoneEdits(worldOnMain = true))
        assertEquals("06 06 35 01 45 76", p.start())
        assertEquals(listOf("1E 00 35 01 04 04 02", "1E 01 45 76 20 04 00"), p.writes.subList(1, 3).map { it.toHex() })
        assertEquals("24 00 01 40 47 AF 2F EC 56 D5 D0 40 21 14 0F 66 A5 50 87 04", p.writes[3].toHex())
        assertTrue(p.writes[4].toHex().startsWith("24 01 "))
        assertEquals(Zones(30277, 309, worldOnMain = true), p.zones)
    }

    @Test fun swapBackAsCasioWroteIt() {
        val p = plan(swapped, worldOnMain = true, ZoneEdits(worldOnMain = false))
        assertEquals("06 06 45 76 35 01", p.start())
        assertEquals(listOf("1E 00 45 76 20 04 00", "1E 01 35 01 04 04 02"), p.writes.subList(1, 3).map { it.toHex() })
        assertEquals(known, p.zones)
    }

    @Test fun summerTimeMovesWithItsCity() {
        assertEquals("01 06 35 01 45 76", plan(watch("06 01 45 76 35 01"), edits = ZoneEdits(worldOnMain = true)).start())
        assertEquals("06 01 45 76 35 01", plan(watch("01 06 35 01 45 76"), worldOnMain = true, ZoneEdits(worldOnMain = false)).start())
    }

    @Test fun summerTimeOfASwappedWatch() {
        assertEquals("06 01 35 01 45 76", plan(swapped, worldOnMain = true, ZoneEdits(homeSummer = On)).start())
        assertEquals("01 06 35 01 45 76", plan(swapped, worldOnMain = true, ZoneEdits(worldSummer = On)).start())
        assertEquals("07 06 35 01 45 76", plan(swapped, worldOnMain = true, at = july).start())
    }

    @Test fun aSwapStaysThroughALaterSync() {
        val p = plan(swapped, worldOnMain = true)
        assertEquals("06 06 35 01 45 76", p.start())
        assertEquals(Zones(30277, 309, worldOnMain = true), p.zones)
    }

    /** Then the small dial shows the new place. */
    @Test fun travellingElsewhereWhileSwapped() {
        val p = plan(swapped, worldOnMain = true, zone = ZoneId.of("Asia/Tokyo"))
        assertEquals("06 06 35 01 67 76", p.start())
        assertEquals(Zones(30311, 309, worldOnMain = true), p.zones)
    }

    @Test fun modesAreTold() = assertEquals(
        Zones(30277, 309, homeSummer = Off, worldSummer = On), plan(watch("00 01 45 76 35 01")).zones,
    )

    private fun onMain(watch: DstWatchState, before: Zones?, zone: ZoneId = kl) = worldIsOnMain(watch, before, zone, testTables)

    @Test fun swapMadeOnTheWatchIsNoticed() {
        assertTrue(onMain(swapped, known))
        assertFalse(onMain(normal, known.copy(worldOnMain = true)))
    }

    @Test fun otherwiseItIsAsLeftLastTime() {
        assertFalse(onMain(normal, known))
        assertTrue(onMain(swapped, known.copy(worldOnMain = true)))
        assertFalse("another app's swap cannot be told from a journey", onMain(swapped, null))
        assertTrue("small dial changed on the watch", onMain(watch("06 06 35 01 A0 00"), known.copy(worldOnMain = true)))
    }

    @Test fun oneCityOnBothDialsIsNoSwap() = assertFalse(onMain(watch("06 06 45 76 45 76"), Zones(30277, 30277)))

    /** Zurich is home then, and Kuala Lumpur the world city. */
    @Test fun arrivingInTheCityOnTheMainDialEndsTheSwap() {
        assertFalse(onMain(swapped, known.copy(worldOnMain = true), zurich))
        assertEquals(30277, plan(swapped, zone = zurich).zones.world)
    }

    private fun ZonePlan.time(at: Instant = now) = mainTime(at).toString()

    @Test fun theTimeIsThatOfTheMainDial() {
        assertEquals("2026-12-25T21:51:12", plan().time())
        assertEquals("2026-12-25T14:51:12", plan(swapped, worldOnMain = true).time())
        assertEquals("2026-07-01T14:00", plan(swapped, worldOnMain = true, at = july).time(july))
    }

    @Test fun theTimeFollowsSummerTimeSetByHand() {
        assertEquals("2026-12-25T22:51:12", plan(edits = ZoneEdits(homeSummer = On)).time())
        assertEquals("2026-12-25T21:51:12", plan(edits = ZoneEdits(homeSummer = Off)).time())
        assertEquals("2026-07-01T13:00", plan(swapped, worldOnMain = true, ZoneEdits(worldSummer = Off), at = july).time(july))
        assertEquals("the small dial does not matter", "2026-12-25T21:51:12", plan(edits = ZoneEdits(worldSummer = On)).time())
    }

    /** What the app shows, for a city and how its summer time is set. */
    @Test fun clocksOfTheDials() {
        fun at(city: Int, s: com.kotaksempit.laras.protocol.SummerTime, t: Instant = now) = testTables.clockOf(city, s)?.let { LocalDateTime.ofInstant(t, it).hour }
        assertEquals(listOf(21, 22, 21), listOf(Auto, On, Off).map { at(30277, it) })
        assertEquals(listOf(14, 15, 14), listOf(Auto, On, Off).map { at(309, it) })
        assertEquals(13, at(309, Off, july))
        assertEquals(null, at(0xFFFF, Auto))
    }
}
