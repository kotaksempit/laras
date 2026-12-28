package com.kotaksempit.laras.protocol

import com.kotaksempit.laras.hex
import com.kotaksempit.laras.toHex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimersTest {
    /** Read from the owner's watch on 2026-12-23: one timer of 10:00. */
    private val before = "01 00 10 00 00 00 00 00 00 00 00 00 00 00 00 00"
    private val pomodoro = "01 00 25 00 00 05 00 00 00 00 00 00 00 00 00 00"

    private fun name(slot: Int, text: String) = byteArrayOf(slot.toByte()) + text.toByteArray().copyOf(18)
    private val names = (1..5).map { name(it, "WORKOUT_$it") }
    private fun decode(settings: String, names: List<ByteArray> = this.names) = decodeTimers(hex(settings), names)
    private fun encode(set: TimerSet, over: String) = encodeTimers(set, hex(over)).toHex()

    @Test fun readsTheCapturedPomodoro() =
        assertEquals(TimerSet(listOf(WatchTimer("WORKOUT_1", 1500), WatchTimer("WORKOUT_2", 300))), decode(pomodoro))

    @Test fun readsNames() = assertEquals(
        listOf("GREEN"),
        decode(before, listOf(hex("01 47 52 45 45 4E 00 00 00 00 00 00 00 00 00 00 00 00 00")) + names.drop(1))!!.timers.map { it.name },
    )

    @Test fun writesAsCasioDid() =
        assertEquals("2A $before", encode(TimerSet(listOf(WatchTimer("WORKOUT_1", 600))), over = pomodoro))

    @Test fun keepsUnknownBytes() = assertEquals(
        "2A 01 00 10 07 00 00 00 00 00 00 00 00 00 00 00 09",
        encode(TimerSet(listOf(WatchTimer("A", 600))), over = "01 00 25 07 00 05 00 00 00 00 00 00 00 00 00 09"),
    )

    @Test fun fillsFromTheTop() = assertEquals(
        "2A 05 00 03 00 00 02 00 00 00 00 00 00 00 00 00 00",
        encode(TimerSet(listOf(WatchTimer("RUN", 180), WatchTimer("WALK", 120)), 5), over = before),
    )

    /** What the owner's watch took and showed on 2026-12-23: 60:00, 20 times. */
    @Test fun limits() {
        val set = TimerSet(listOf(WatchTimer("WORKOUT_1", 3600), WatchTimer("WORKOUT_2", 1)), 20)
        assertEquals("2A 14 00 60 00 01 00 00 00 00 00 00 00 00 00 00 00", encode(set, over = before))
        assertEquals(set, decode("14 00 60 00 01 00 00 00 00 00 00 00 00 00 00 00"))
        assertEquals(20 * 3601, set.totalSeconds)
    }

    @Test fun namesOfUnusedSlotsAreReset() {
        val writes = encodeTimerNames(TimerSet(listOf(WatchTimer("RUN", 180), WatchTimer("", 120))))
        assertEquals("44 01 52 55 4E 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00", writes[0].toHex())
        assertEquals((2..5).map { (byteArrayOf(0x44) + name(it, "WORKOUT_$it")).toHex() }, writes.drop(1).map { it.toHex() })
    }

    @Test fun gapsAreSkippedWhenReading() = assertEquals(
        listOf(WatchTimer("WORKOUT_1", 15), WatchTimer("WORKOUT_3", 10)),
        decode("02 15 00 00 00 00 00 10 00 00 00 00 00 00 00 00")!!.timers,
    )

    @Test fun notUnderstoodIsNull() {
        assertNull(decode("01 00 10"))
        assertNull(decode("01 1E 10 00 00 00 00 00 00 00 00 00 00 00 00 00"))
        assertNull(decode("01 75 10 00 00 00 00 00 00 00 00 00 00 00 00 00"))
        assertNull(decode(before, names.take(4)))
        assertNull(decode(before, listOf(ByteArray(0)) + names.drop(1)))
    }

    @Test fun cleansNames() {
        assertEquals("WARM_UP_", cleanTimerName("warm up é!"))
        assertEquals("ABCDEFGHIJKLMN", cleanTimerName("abcdefghijklmnopqrst"))
        assertEquals("A/+-_?&9", cleanTimerName("a/+-_?&9"))
        assertEquals("", cleanTimerName(""))
    }

    @Test fun sentNamesAreWhatTheWatchWillHold() = assertEquals(
        TimerSet(listOf(WatchTimer("WARM_UP", 60), WatchTimer("WORKOUT_2", 30)), 3),
        TimerSet(listOf(WatchTimer("warm up", 60), WatchTimer("é", 30)), 3).asSent(),
    )

    @Test fun plainTimer() {
        assertEquals(600, decodePlainTimer(hex("00 0A 00 00 00")))
        assertEquals("18 00 0B 00 00 07", encodePlainTimer(660, hex("00 0A 00 00 07")).toHex())
        assertEquals("18 01 00 00", encodePlainTimer(3600, hex("00 0A 00")).toHex())
        assertNull(decodePlainTimer(hex("00 0A")))
    }

    /** Sent by Casio's app to the owner's MTG-B4000 on 2026-12-25. */
    @Test fun plainTimerAsCasioDid() {
        val held = hex("00 0B" + " 00".repeat(11))
        fun sent(minutes: Int) = encodePlainTimer(minutes * 60, held).toHex()
        assertEquals("18 01 0C" + " 00".repeat(11), sent(72))
        assertEquals("18" + " 00".repeat(13), sent(24 * 60))
        assertEquals(24 * 3600, decodePlainTimer(ByteArray(13)))
    }
}
