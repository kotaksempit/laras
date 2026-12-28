package com.kotaksempit.laras.zone

import com.kotaksempit.laras.protocol.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.kotaksempit.laras.tide.Ports
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class CityTablesTest {
    private val tables = testTables

    @Test fun parsesKualaLumpur() {
        val h = tables.homeCityFor(ZoneId.of("Asia/Kuala_Lumpur"))!!
        assertEquals(30277, h.cityNo)
        assertEquals(480, h.utcOffsetMinutes)
        assertEquals(0, h.ruleId)
        assertEquals(LatLon(3.139, 101.68685), tables.positionFor(h))
    }

    @Test fun parsesLondonWt() {
        val w = tables.wtCity(160)!!
        assertEquals(2, w.ruleId)
        assertEquals("London", w.name)
        assertEquals("UK", w.country)
        assertEquals(ZoneId.of("Europe/London"), tables.zoneFor(w))
    }

    @Test fun fractionalOffsets() {
        assertEquals(345, tables.homeCityFor(ZoneId.of("Asia/Kathmandu"))!!.utcOffsetMinutes)
        assertEquals(330, tables.homeCityFor(ZoneId.of("Asia/Kolkata"))!!.utcOffsetMinutes)
    }

    @Test fun anyCityNumberResolves() {
        assertEquals("Kuala Lumpur", tables.cityName(30277))
        assertEquals(ZoneId.of("Asia/Kuala_Lumpur"), tables.zoneForCity(30277))
        assertEquals("London", tables.cityName(160))
        assertEquals(ZoneId.of("Europe/London"), tables.zoneForCity(160))
        assertEquals("UTC", tables.cityName(0))
        assertEquals(ZoneId.of("UTC"), tables.zoneForCity(0))
        assertNull(tables.cityName(0xFFFD))
        assertNull(tables.zoneForCity(0xFFFD))
    }

    @Test fun utcRowHasNoPosition() = assertNull(tables.wtCity(0)!!.position)

    @Test fun unknownLookups() {
        assertNull(tables.homeCityFor(ZoneId.of("GMT+03:00")))
        assertNull(tables.wtCity(0xFFFD))
    }

    @Test fun selectableSortedByName() {
        val names = tables.selectableWt.map { it.name }
        assertTrue(names.size > 300)
        assertEquals(names.sortedBy { it.lowercase() }, names)
    }

    @Test fun utcCanBePicked() {
        assertEquals(0, tables.search("").first().cityNo)
        assertEquals(listOf(0), tables.search(" UTC ").map { it.cityNo })
    }

    @Test fun searchMatchesNameAndCountry() {
        assertTrue(tables.search("lond").any { it.cityNo == 160 })
        assertTrue(tables.search("japan").any { it.cityNo == 281 })
        assertTrue(tables.search("nowhere at all").isEmpty())
    }

    @Test fun radioIdForOffsets() {
        assertEquals(3, radioIdFor(480))
        assertEquals(2, radioIdFor(540))
        assertEquals(4, radioIdFor(0))
        assertEquals(4, radioIdFor(120))
        assertEquals(1, radioIdFor(-300))
        assertEquals(1, radioIdFor(-480))
        assertEquals(0, radioIdFor(-540))
        assertEquals(0, radioIdFor(330))
        assertEquals(0, radioIdFor(-210))
    }

    private val christmas = Instant.parse("2026-12-25T00:00:00Z")
    private fun clock(zone: String) = tables.clockFor(ZoneId.of(zone), christmas)!!.let { Triple(it.utcOffsetMinutes, it.dstDiffMinutes, it.ruleId) }

    /** Not Casablanca: Morocco gave up changing its clocks in 2026, which only newer Javas know. */
    @Test fun clocksTheTableKnowsStayAsTheyAre() =
        listOf("Asia/Kuala_Lumpur", "Europe/London", "America/New_York", "Australia/Sydney", "Australia/Lord_Howe").forEach {
            assertEquals(it, tables.homeCityFor(ZoneId.of(it)), tables.clockFor(ZoneId.of(it), christmas))
        }

    /** Casio's table has their old rules. */
    @Test fun clocksThatHaveChangedSinceComeFromAnotherCity() {
        assertEquals("as Hobart", Triple(600, 60, 4), clock("Antarctica/Macquarie"))
        assertEquals("as Nuuk", Triple(-120, 60, 31), clock("America/Scoresbysund"))
    }

    @Test fun everyClockOfThePortsIsRight() {
        val ports = Ports.parse(File("src/main/assets/tides/ports.txt").readText()).all
        ports.map { it.zone }.distinct().forEach { zone ->
            val c = tables.clockFor(ZoneId.of(zone), christmas)!!
            val real = (0L..365).map { ZoneId.of(zone).rules.getOffset(christmas.plusSeconds(it * 86_400)).totalSeconds / 60 }.toSet()
            assertEquals(zone, real, if (c.ruleId == 0) setOf(c.utcOffsetMinutes) else setOf(c.utcOffsetMinutes, c.utcOffsetMinutes + c.dstDiffMinutes))
        }
    }

    /** Abu Dhabi, San Francisco and a hundred others showed no time, Mecca that of Spain. */
    @Test fun everyWorldCityHasAClockLikeItsOwn() {
        val rows = tables.ht.associateBy { it.zoneId }
        val wrong = tables.wt.filter { it.cityNo != 0 }.mapNotNull { c ->
            val zone = tables.zoneFor(c)
            val clock = if (zone is ZoneOffset) Triple(zone.totalSeconds / 60, 60, 0) else rows[zone?.id]?.let { Triple(it.utcOffsetMinutes, it.dstDiffMinutes, it.ruleId) }
            "${c.name}: $zone".takeIf { clock != Triple(c.utcOffsetMinutes, c.dstDiffMinutes, c.ruleId) }
        }
        assertEquals("${wrong.size}", emptyList<String>(), wrong)
    }

    /** They were all given the position of the first city without an airport. */
    @Test fun homeWithoutAnAirportIsNotElsewhere() {
        fun position(zone: String) = tables.positionFor(tables.homeCityFor(ZoneId.of(zone))!!)
        assertEquals(tables.wt.single { it.name == "Kampala" }.position, position("Africa/Kampala"))
        assertNull(position("Africa/Ceuta"))
    }

    @Test fun cityWithoutAZoneOfItsOwnGoesAsItsNeighbours() {
        fun zone(name: String, country: String) = testTables.zoneFor(testTables.wt.single { it.name == name && it.country == country })?.id
        assertEquals("Asia/Dubai", zone("Abu Dhabi", "United Arab Emirates"))
        assertEquals("America/Los_Angeles", zone("San Francisco", "United States"))
        assertEquals("not Greenland, which left that time", "Atlantic/Azores", zone("Ponta Delgada", "Portugal"))
        assertEquals("+03:00", zone("Doha", "Qatar"))
        assertEquals("not that of Argentina", "-04:00", zone("San Juan", "Puerto Rico"))
    }
}
