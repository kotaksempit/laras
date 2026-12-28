package com.kotaksempit.laras.ui

import com.kotaksempit.laras.data.PendingEdits
import com.kotaksempit.laras.data.WatchSnapshot
import com.kotaksempit.laras.protocol.SummerTime.Auto
import com.kotaksempit.laras.protocol.SummerTime.Off
import com.kotaksempit.laras.protocol.SummerTime.On
import com.kotaksempit.laras.protocol.ZoneEdits
import com.kotaksempit.laras.protocol.Zones
import com.kotaksempit.laras.zone.testTables
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class DialsTest {
    private val held = Zones(home = 30277, world = 309, worldSummer = On)
    private val kl = ZoneId.of("Asia/Kuala_Lumpur")
    private val now = Instant.parse("2026-12-25T13:51:12Z")

    private fun shown(pending: PendingEdits = PendingEdits(), wtCity: Int = 309) = shownZones(WatchSnapshot(zones = held, wtCity = wtCity), pending)

    @Test fun whatIsChosenShowsBeforeItIsOnTheWatch() {
        assertEquals(held, shown())
        assertEquals(held.copy(worldOnMain = true, homeSummer = Off), shown(PendingEdits(zones = ZoneEdits(worldOnMain = true, homeSummer = Off))))
        assertEquals(null, shownZones(WatchSnapshot(), PendingEdits()))
    }

    @Test fun aNewCityBeginsWithAutomaticSummerTime() {
        val city = PendingEdits(wtCity = 281)
        assertEquals(Zones(30277, 281), shown(city, wtCity = 281))
        assertEquals(Zones(30277, 281, worldSummer = Off), shown(city.copy(zones = ZoneEdits(worldSummer = Off)), wtCity = 281))
    }

    @Test fun homeIsWhereThePhoneIsUnlessSetByHand() {
        fun hour(z: ZoneId) = now.atZone(z).hour
        assertEquals(kl, homeClock(testTables, kl, Auto))
        assertEquals(listOf(22, 21), listOf(On, Off).map { hour(homeClock(testTables, kl, it)) })
        val unknown = ZoneId.of("GMT+03:00")
        assertEquals(unknown, homeClock(testTables, unknown, On))
    }
}
