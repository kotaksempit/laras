package com.kotaksempit.laras.zone

import com.kotaksempit.laras.hex
import com.kotaksempit.laras.protocol.DstWatchState
import com.kotaksempit.laras.protocol.WatchModel
import com.kotaksempit.laras.protocol.encodeCityName
import com.kotaksempit.laras.toHex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class ZoneSyncPlannerTest {
    private val tables = testTables
    private val kl = ZoneId.of("Asia/Kuala_Lumpur")
    private val october = Instant.parse("2026-10-30T06:30:00Z")
    private val july = Instant.parse("2026-07-01T06:30:00Z")

    @Test fun klPhoneLondonWtOctober() {
        val p = planZoneSync(october, kl, DstWatchState(6, 6, 30277, 160), emptyMap(), tables)
        assertEquals(5, p.writes.size)
        assertArrayEquals(hex("1D 00 01 06 06 45 76 A0 00 FF FF FF FF FF FF"), p.writes[0])
        assertArrayEquals(hex("1E 00 45 76 20 04 00"), p.writes[1])
        assertArrayEquals(hex("1E 01 A0 00 00 04 02"), p.writes[2])
        assertArrayEquals(hex("24 00 01"), p.writes[3].copyOf(3))
        assertEquals(0x03.toByte(), p.writes[3][19])
        assertArrayEquals(hex("24 01 01 40 49 C1 17 2E F0 AE 53 BF C0 10 0E 6A FC CE 1C 04"), p.writes[4])
    }

    @Test fun londonDstInJuly() {
        val p = planZoneSync(july, kl, DstWatchState(6, 6, 30277, 160), emptyMap(), tables)
        assertEquals(6, p.state.htState)
        assertEquals(7, p.state.wtState)
    }

    @Test fun manualWtStateKept() {
        val p = planZoneSync(july, kl, DstWatchState(6, 0, 30277, 160), emptyMap(), tables)
        assertEquals(0, p.state.wtState)
    }

    @Test fun htChangeSetsAuto() {
        val p = planZoneSync(october, kl, DstWatchState(0, 6, 30311, 160), emptyMap(), tables)
        assertEquals(6, p.state.htState)
        assertEquals(30277, p.state.htCity)
    }

    @Test fun phoneInLondonSummerSetsHtDst() {
        val p = planZoneSync(july, ZoneId.of("Europe/London"), DstWatchState(6, 6, 30277, 160), emptyMap(), tables)
        assertEquals(7, p.state.htState)
        assertEquals(30439, p.state.htCity)
    }

    @Test fun newWtCityApplied() {
        val p = planZoneSync(october, kl, DstWatchState(6, 0, 30277, 160), emptyMap(), tables, newWtCity = 281)
        assertEquals(281, p.state.wtCity)
        assertEquals(6, p.state.wtState)
        assertArrayEquals(hex("1E 01 19 01 24 04 00"), p.writes[2])
        assertEquals(0x02.toByte(), p.writes[4][19])
    }

    @Test fun unknownZoneFallsBackToFFFD() {
        val p = planZoneSync(october, ZoneId.of("GMT+03:00"), DstWatchState(6, 6, 30277, 160), emptyMap(), tables)
        assertEquals(0xFFFD, p.state.htCity)
        assertEquals(6, p.state.htState)
        assertArrayEquals(hex("1E 00 FD FF 0C 04 00"), p.writes[1])
        assertEquals(0x10.toByte(), p.writes[3][2])
    }

    @Test fun unknownWtCopiesWatchSetting() {
        val p = planZoneSync(
            october, kl, DstWatchState(6, 6, 30277, 0xFFFD),
            mapOf(1 to hex("01 FD FF 14 04 07")), tables,
        )
        assertArrayEquals(hex("1E 01 FD FF 14 04 07"), p.writes[2])
        assertArrayEquals(hex("24 01 00"), p.writes[4].copyOf(3))
    }

    @Test fun unknownWtWithoutWatchSetting() {
        val p = planZoneSync(october, kl, DstWatchState(6, 6, 30277, 0xFFFF), emptyMap(), tables)
        assertArrayEquals(hex("1E 01 FF FF 00 04 00"), p.writes[2])
    }

    @Test fun utcWtCity() {
        val p = planZoneSync(october, kl, DstWatchState(6, 6, 30277, 0), emptyMap(), tables)
        assertArrayEquals(hex("24 01 01 40 49 C0 00 00 00 00 00" + " 00".repeat(8) + " 00"), p.writes[4])
    }

    private fun gbx(now: Instant, zone: ZoneId, watch: DstWatchState, newWtCity: Int? = null) =
        planZoneSync(now, zone, watch, emptyMap(), tables, newWtCity, WatchModel.GBX_100)

    @Test fun gbxMatchesCapture() {
        val p = gbx(october, kl, DstWatchState(2, 2, 30277, 0))
        assertEquals(listOf("1D", "1E", "1E", "24", "24", "1F", "1F"), p.writes.map { it.toHex().take(2) })
        assertArrayEquals(hex("1D 00 01 02 02 45 76 00 00 FF FF FF FF FF FF"), p.writes[0])
        assertArrayEquals(hex("1E 01 00 00 00 00 00"), p.writes[2])
        assertArrayEquals(encodeCityName(0, "KUALA LUMPUR"), p.writes[5])
        assertArrayEquals(encodeCityName(1, "(UTC)"), p.writes[6])
    }

    @Test fun gbxLondonSummerIsAutoPlusOn() =
        assertEquals(3, gbx(july, kl, DstWatchState(2, 2, 30277, 160)).state.wtState)

    @Test fun gbxNewCityIsAutomatic() =
        assertEquals(2, gbx(october, kl, DstWatchState(2, 0, 30277, 160), newWtCity = 281).state.wtState)

    @Test fun gbxManualStateKept() =
        assertEquals(1, gbx(october, kl, DstWatchState(2, 1, 30277, 160)).state.wtState)

    @Test fun longCityNameTruncated() {
        val city = tables.wt.first { it.watchName == "FERNANDO DE NORONHA" }
        val p = gbx(october, kl, DstWatchState(2, 2, 30277, city.cityNo))
        assertArrayEquals(encodeCityName(1, "FERNANDO DE NORONH"), p.writes[6])
        assertEquals(20, p.writes[6].size)
    }

    @Test fun unknownWorldCityNameNotWritten() {
        val p = gbx(october, kl, DstWatchState(2, 2, 30277, 0xFFFD))
        assertEquals(6, p.writes.size)
        assertArrayEquals(hex("1F 00"), p.writes.last().copyOf(2))
    }

    @Test fun homeNameSpecialCases() {
        assertArrayEquals(encodeCityName(0, "(TOKYO)"), gbx(october, ZoneId.of("Asia/Tokyo"), DstWatchState(2, 2, 30277, 0)).writes[5])
        assertArrayEquals(encodeCityName(0, "GMT+03:00"), gbx(october, ZoneId.of("GMT+03:00"), DstWatchState(2, 2, 30277, 0)).writes[5])
    }

    @Test fun worldCityHeldAsHomeNumberIsNamed() =
        assertArrayEquals(encodeCityName(1, "KUALA LUMPUR"), gbx(october, kl, DstWatchState(2, 2, 30277, 30277)).writes[6])
}
