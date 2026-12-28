package com.kotaksempit.laras.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** A log as the watch sends it, with nothing noted yet but what the test puts in: pairs of place and value. */
fun statusLog(vararg set: Pair<Int, Int>): ByteArray {
    val b = ByteArray(STATUS_LOG_SIZE)
    for (slot in 0 until 24) {
        intArrayOf(0, 1, 2, 3, 5, 7).forEach { b[slot * 14 + it] = -1 }
        b[slot * 14 + 6] = 0x7F
    }
    for (i in 0 until 18) {
        b[356 + i] = -1
        b[374 + i] = 0x7F
        b[392 + i] = -1
    }
    set.forEach { (at, value) -> b[at] = value.toByte() }
    return b
}

class StatusLogTest {
    private val now = Instant.parse("2026-12-25T13:44:49Z")

    @Test fun anEmptiedLogHasNothing() = assertEquals(StatusLog(emptyMap(), emptyMap()), parseStatusLog(statusLog(), now))

    @Test fun slotsAreTwoHoursEachNewestFirst() {
        val log = parseStatusLog(statusLog(5 to 0x12, 6 to 0x1E, 14 to 0x0B, 23 * 14 + 13 to 0x21), now)
        val at = Instant.parse("2026-12-25T12:00:00Z").epochSecond / SLOT_S
        assertEquals(setOf(at, at - 1, at - 23), log.slots.keys)
        assertEquals(18, log.slots[at]!!.battery)
        assertNull(log.slots[at - 1]!!.battery)
        assertEquals(1 + 2, log.slots[at - 23]!!.lightAndSound)
    }

    @Test fun windowsAreTheEightHoursThatAreOver() {
        val log = parseStatusLog(statusLog(356 to 18, 374 to 30, 392 to 12, 393 to 0, 409 to 9), now)
        val at = Instant.parse("2026-12-25T00:00:00Z").epochSecond / WINDOW_S // until 08:00
        assertEquals(mapOf(at to StatusWindow(18, 30, 30), at - 1 to StatusWindow(null, null, 0), at - 17 to StatusWindow(null, null, 9)), log.windows)
    }

    @Test fun powerIsCoded() = assertEquals(
        listOf(0, 9, 10, 100, 200, 1000, null, null), listOf(0, 9, 10, 19, 20, 28, 29, 255).map(::solarPower),
    )

    @Test fun coldIsBelowZero() = assertEquals(-3, parseStatusLog(statusLog(374 to 0xFD), now).windows.values.single().temperature)

    @Test fun anotherSizeIsRefused() = assertTrue(runCatching { parseStatusLog(ByteArray(413), now) }.isFailure)

    @Test fun whatIsOnlyPartlyNotedAddsUp() {
        val before = parseStatusLog(statusLog(5 to 18, 6 to 30, 7 to 0, 13 to 0x01, 11 to 0x12), now).slots.values.single()
        val after = parseStatusLog(statusLog(0 to 0x63, 1 to 0x60, 10 to 1, 13 to 0x20, 11 to 0x23), now).slots.values.single()
        val both = before + after
        assertEquals(both, after + before)
        assertEquals(18, both.battery)
        assertEquals(0x63, both.bytes[0])
        assertEquals(3, both.lightAndSound)
        assertTrue(both.radio)
        assertEquals("the same once more changes nothing", both, both + after)
        assertEquals(0x33, both.bytes[11])
    }

    @Test fun troubleWithTheHands() {
        fun trouble(vararg set: Pair<Int, Int>) = parseStatusLog(statusLog(5 to 18, *set), now).slots.values.single().handTrouble
        assertEquals(listOf(false, false, false), listOf(trouble(), trouble(11 to 4, 12 to 4), trouble(12 to 0x10)))
        assertEquals(List(5) { true }, listOf(trouble(11 to 5), trouble(12 to 5), trouble(11 to 0x10), trouble(11 to 0x20), trouble(12 to 0x20)))
    }
}
