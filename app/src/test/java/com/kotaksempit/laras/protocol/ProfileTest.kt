package com.kotaksempit.laras.protocol

import com.kotaksempit.laras.hex
import com.kotaksempit.laras.toHex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** All values here are invented. */
class ProfileTest {
    // 123 cm, 45 kg, 1901-02-03, each pair of digits inverted, low pair first
    private val payload = hex("00 DC FE BA FF FE E6 FD FC")
    private val someone = Profile(false, false, false, false, false, height = 123, weight = 45, year = 1901, month = 2, day = 3)

    @Test fun decodes() = assertEquals(someone, decodeProfile(payload))

    @Test fun switches() {
        fun first(b: Int) = decodeProfile(payload.copyOf().also { it[0] = b.toByte() })
        assertEquals(someone.copy(female = true), first(1))
        assertEquals(someone.copy(rightWrist = true), first(2))
        assertEquals(someone.copy(feet = true), first(4))
        assertEquals(someone.copy(pounds = true), first(8))
        assertEquals(someone.copy(joules = true), first(0x10))
    }

    @Test fun encodesBack() {
        assertEquals("45 " + payload.toHex(), encodeProfile(payload, someone).toHex())
        val other = Profile(true, true, true, true, true, height = 60, weight = 120, year = 2003, month = 11, day = 30)
        assertEquals(other, decodeProfile(encodeProfile(payload, other).drop(1).toByteArray()))
    }

    @Test fun unknownBitsAreKept() {
        val odd = payload.copyOf().also { it[0] = 0xE0.toByte() } + 0x55
        assertEquals("45 " + odd.toHex(), encodeProfile(odd, someone).toHex())
        assertEquals("45 E1 " + odd.toHex().drop(3), encodeProfile(odd, someone.copy(female = true)).toHex())
    }

    @Test fun notDigitsIsNotUnderstood() {
        assertEquals(null, decodeProfile(ByteArray(9))) // FF everywhere once turned over
        assertEquals(null, decodeProfile(payload.copyOf(8)))
    }

    @Test fun neverGivenIsAllZeros() = assertFalse(decodeProfile(hex("00 FF FF FF FF FF FF FF FF"))!!.given)

    @Test fun given() = assertEquals(true, someone.given)

    @Test fun unitsConvertTheValues() {
        val feet = someone.withFeet(true)
        assertEquals(48, feet.height) // 48.4 in
        assertEquals(true, feet.feet)
        assertEquals(122, feet.withFeet(false).height) // 121.9 cm
        assertEquals(99, someone.withPounds(true).weight) // 99.2 lb
        assertEquals(45, someone.withPounds(true).withPounds(false).weight)
        assertEquals(someone, someone.withFeet(false).withPounds(false))
    }

    @Test fun neverPrinted() = listOf("123", "45", "1901").forEach { assertFalse(it in "$someone") }
}
