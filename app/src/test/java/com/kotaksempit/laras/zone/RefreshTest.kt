package com.kotaksempit.laras.zone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class RefreshTest {
    private val kl = ZoneId.of("Asia/Kuala_Lumpur")
    private val london = ZoneId.of("Europe/London")
    private val october = Instant.parse("2026-10-30T06:30:00Z")
    private val july = Instant.parse("2026-07-01T06:30:00Z")

    @Test fun refreshIn6Hours() = assertEquals(Instant.parse("2026-10-30T12:30:00Z"), nextRefresh(october, kl))

    @Test fun refreshAtDstChange() =
        assertEquals(Instant.parse("2026-10-25T01:00:00Z"), nextRefresh(Instant.parse("2026-10-25T00:00:00Z"), london))

    @Test fun refreshAtTheWorldCitysClockChange() =
        assertEquals(Instant.parse("2026-10-25T01:00:00Z"), nextRefresh(Instant.parse("2026-10-25T00:00:00Z"), kl, listOf(london)))

    @Test fun stampChangesWithDstAndZone() {
        assertNotEquals(zoneStamp(july, london), zoneStamp(october, london))
        assertNotEquals(zoneStamp(july, kl), zoneStamp(july, ZoneId.of("Asia/Singapore")))
        assertEquals(zoneStamp(july, kl), zoneStamp(october, kl))
    }
}
