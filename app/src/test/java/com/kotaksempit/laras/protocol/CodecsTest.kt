package com.kotaksempit.laras.protocol

import com.kotaksempit.laras.hex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class CodecsTest {
    @Test fun findPhoneMessages() {
        assertEquals(true, findPhone(hex("0A 02")))
        assertEquals(false, findPhone(hex("0A 00")))
        listOf("0A", "0A 01", "0B 02", "").forEach { assertEquals(it, null, findPhone(hex(it))) }
    }

    @Test fun currentTime() = assertArrayEquals(
        hex("09 EA 07 0A 1E 0E 1E 00 05 80 01"),
        encodeCurrentTime(LocalDateTime.of(2026, 10, 30, 14, 30, 0, 500_000_000)),
    )

    @Test fun dstWatchStateRoundTrip() {
        val b = hex("1D 00 01 06 06 45 76 A0 00 FF FF FF FF FF FF")
        val s = DstWatchState.decode(b.copyOfRange(1, b.size))
        assertEquals(DstWatchState(6, 6, 30277, 160), s)
        assertArrayEquals(b, s.encode())
    }

    @Test fun dstSetting() {
        assertArrayEquals(hex("1E 00 45 76 20 04 00"), encodeDstSetting(0, 30277, 480, 60, 0))
        assertArrayEquals(hex("1E 01 A0 00 00 04 02"), encodeDstSetting(1, 160, 0, 60, 2))
    }

    @Test fun encodesFractionalAndNegativeOffsets() {
        assertEquals(0xEC.toByte(), encodeDstSetting(0, 1, -300, 60, 1)[4])
        assertEquals(0x16.toByte(), encodeDstSetting(0, 1, 330, 60, 0)[4])
        assertEquals(0x17.toByte(), encodeDstSetting(0, 1, 345, 60, 0)[4])
        assertEquals(0xF2.toByte(), encodeDstSetting(0, 1, -210, 60, 0)[4])
    }

    @Test fun locationRadio() {
        assertArrayEquals(
            hex("24 01 01 40 49 C1 17 2E F0 AE 53 BF C0 10 0E 6A FC CE 1C 04"),
            encodeLocationRadio(1, LatLon(51.50852, -0.12549), 4),
        )
        assertArrayEquals(hex("24 00 10" + " 00".repeat(17)), encodeLocationRadio(0, null, 0))
    }

    @Test fun appInfo() {
        val id = ByteArray(10) { (it + 1).toByte() }
        val enc = encodeAppInfo(id)
        assertArrayEquals(hex("22 01 02 03 04 05 06 07 08 09 0A 02"), enc)
        val payload = enc.copyOfRange(1, enc.size)
        assertTrue(appInfoMatches(payload, id))
        assertFalse(appInfoMatches(payload, ByteArray(10)))
        assertFalse(appInfoMatches(payload.copyOf().also { it[10] = 1 }, id))
        assertFalse(appInfoMatches(ByteArray(4), id))
    }

    @Test fun reason() {
        assertEquals(3, connectionReason(hex("00 00 00 00 00 00 00 03")))
        assertEquals(-1, connectionReason(ByteArray(3)))
    }

    @Test fun cityName() {
        assertArrayEquals(
            hex("1F 00 4B 55 41 4C 41 20 4C 55 4D 50 55 52 00 00 00 00 00 00"),
            encodeCityName(0, "KUALA LUMPUR"),
        )
        assertEquals("FERNANDO DE NORONH", String(encodeCityName(1, "FERNANDO DE NORONHA"), 2, 18))
        assertEquals("S?O", String(encodeCityName(1, "SÃO"), 2, 3))
    }
}
