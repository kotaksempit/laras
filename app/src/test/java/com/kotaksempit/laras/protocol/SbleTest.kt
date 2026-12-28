package com.kotaksempit.laras.protocol

import com.kotaksempit.laras.hex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SbleTest {
    private val raw = hex("01 02 03 04 0C 28 00 04 00 03 40 FF FF 05")

    @Test fun userConnectRepairsDefaults() {
        val out = Sble(raw).forUserConnect(newPairing = false).payload
        assertArrayEquals(hex("0A 0A 0A 06 00 28 00 04 00 03 40 00 1E 05"), out)
        assertTrue(Sble(out).autoAdjustEnabled)
    }

    @Test fun keepsQualcommAlertBytes() {
        val real = hex("0F 0F 0F 06 00 50 00 04 00 01 00 00 1E 03")
        assertArrayEquals(real, Sble(real).forUserConnect(newPairing = false).payload)
    }

    @Test fun invalidOffBecomesDisabled() {
        val s = Sble(raw.copyOf().also { it[11] = 0xFE.toByte() }).forUserConnect(false)
        assertEquals(0x80.toByte(), s.payload[11])
        assertFalse(s.autoAdjustEnabled)
    }

    @Test fun newPairingResetsSchedule() {
        val p = raw.copyOf().also { it[11] = 0x86.toByte(); it[12] = 0x0F }
        val s = Sble(p).forUserConnect(newPairing = true)
        assertEquals(0x80.toByte(), s.payload[11])
        assertEquals(0x1E.toByte(), s.payload[12])
    }

    @Test fun withAutoAdjustPreservesHour() {
        val s = Sble(raw.copyOf().also { it[11] = 0x06 })
        val off = s.withAutoAdjust(false)
        assertEquals(0x86.toByte(), off.payload[11])
        assertEquals(0x06.toByte(), off.withAutoAdjust(true).payload[11])
    }

    @Test fun terminate() = assertEquals(0.toByte(), Sble(raw).withTerminate().payload[9])

    @Test fun encodePrefixesClass() = assertArrayEquals(byteArrayOf(0x11) + raw, Sble(raw).encode())

    @Test fun sbleShortPayload() {
        val s = Sble(hex("01 02 03 04 0C"))
        assertEquals(5, s.forUserConnect(false).payload.size)
        assertEquals(5, s.withAutoAdjust(false).withTerminate().payload.size)
    }

    @Test fun doesNotMutateInput() {
        val copy = raw.copyOf()
        Sble(raw).forUserConnect(false).withAutoAdjust(false).withTerminate()
        assertArrayEquals(copy, raw)
    }
}
