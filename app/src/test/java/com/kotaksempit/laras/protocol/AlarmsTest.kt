package com.kotaksempit.laras.protocol

import com.kotaksempit.laras.hex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmsTest {
    @Test fun dailyAlarm() {
        assertEquals(listOf(Alarm(true, false, 7, 0, snooze = false)), decodeAlarms(hex("40 00 07 00")))
        assertArrayEquals(hex("15 40 00 07 00"), encodeAlarms(hex("00 00 00 00"), listOf(Alarm(true, false, 7, 0))))
    }

    @Test fun oneTimeAndOff() {
        assertEquals(Alarm(true, true, 6, 30, snooze = false), decodeAlarms(hex("60 00 06 1E"))[0])
        assertEquals(Alarm(false, false, 6, 30, snooze = false), decodeAlarms(hex("00 00 06 1E"))[0])
    }

    @Test fun encodePreservesUnknownBits() {
        val orig = hex("81 5A 06 30")
        assertArrayEquals(hex("15 81 5A 06 30"), encodeAlarms(orig, listOf(Alarm(false, false, 6, 0x30))))
        assertEquals(0xE1.toByte(), encodeAlarms(orig, listOf(Alarm(true, true, 6, 0x30)))[1])
    }

    @Test fun alarmOddLengths() {
        assertEquals(emptyList<Alarm>(), decodeAlarms(ByteArray(0)))
        assertEquals(1, decodeAlarms(hex("40 00 07 00 AA BB")).size)
        assertArrayEquals(hex("15 40 00 08 00 AA BB"), encodeAlarms(hex("40 00 07 00 AA BB"), listOf(Alarm(true, false, 8, 0))))
        assertArrayEquals(hex("15 AA"), encodeAlarms(hex("AA"), listOf(Alarm(true, false, 8, 0))))
    }

    /** The GBX-100 capture, except byte 1 of each slot, which is kept as the watch reported it. */
    @Test fun gbxAlarms2To5() = assertArrayEquals(
        hex("16 40 00 00 01 00 00 00 00 00 00 00 00 00 00 00 00"),
        encodeAlarms(ByteArray(16), listOf(Alarm(true, false, 0, 1)) + List(3) { Alarm(false, false, 0, 0) }, Cls.ALARM_2_5),
    )

    @Test fun gbxAlarm1KeepsBit10() = assertArrayEquals(
        hex("15 50 00 05 1E"),
        encodeAlarms(hex("50 00 00 00"), listOf(Alarm(true, false, 5, 30))),
    )

    @Test fun snooze() {
        assertEquals(Alarm(true, false, 5, 30, snooze = true), decodeAlarms(hex("50 00 05 1E"))[0])
        assertEquals(false, decodeAlarms(hex("40 00 05 1E"))[0].snooze)
        val off = decodeAlarms(hex("50 00 05 1E")).map { it.copy(snooze = false) }
        assertArrayEquals(hex("15 40 00 05 1E"), encodeAlarms(hex("50 00 05 1E"), off))
        assertArrayEquals(hex("15 D0 00 05 1E"), encodeAlarms(hex("80 00 05 1E"), off.map { it.copy(snooze = true) }))
        assertArrayEquals("kept for when it is on again", hex("15 10 00 05 1E"), encodeAlarms(hex("50 00 05 1E"), off.map { it.copy(enabled = false, snooze = true) }))
    }

    /** The watch may well drop the snooze of an alarm that is off. */
    @Test fun snoozeOnlyCountsForAlarmsThatAreOn() {
        assertTrue(sameAlarms(hex("10 00 05 1E"), hex("00 00 05 1E")))
        assertFalse(sameAlarms(hex("50 00 05 1E"), hex("40 00 05 1E")))
        assertFalse(sameAlarms(hex("50 00 05 1E"), hex("10 00 05 1E")))
    }

    @Test fun onlyChangedAlarmsAreSent() {
        val held = listOf(Alarm(true, false, 5, 30, snooze = true), Alarm(true, false, 6, 0, snooze = true), Alarm(false, true, 0, 0, snooze = false))
        val app = List(3) { Alarm(false, false, it, 1) }
        assertEquals(listOf(held[0], Alarm(false, false, 1, 1, snooze = true), held[2]), mergeAlarms(held, app, setOf(1)))
        assertEquals("snooze not known", listOf(true, true, false), mergeAlarms(held, app, null).map { it.snooze })
        assertEquals(listOf(0, 1, 2), mergeAlarms(held, app, null).map { it.hour })
        assertEquals(held, mergeAlarms(held, emptyList(), setOf(1)))
    }

    @Test fun sameAlarmsIgnoresUnknownByte() {
        assertTrue(sameAlarms(hex("50 40 05 1E"), hex("50 00 05 1E")))
        assertFalse(sameAlarms(hex("50 00 05 1E"), hex("50 00 05 1F")))
        assertFalse(sameAlarms(hex("50 00 05 1E"), hex("50 00 05")))
    }
}
