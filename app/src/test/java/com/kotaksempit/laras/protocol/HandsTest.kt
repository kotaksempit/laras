package com.kotaksempit.laras.protocol

import com.kotaksempit.laras.hex
import com.kotaksempit.laras.toHex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** As recorded from Casio's app on 25 December 2026, but where it says otherwise. */
class HandsTest {
    @Test fun framing() = assertEquals(
        listOf("1A 04 06 00 00 00", "1A 04 04 00 00 00", "1A 04 07 00 00 00"), listOf(OPEN_HANDS, LEAVE_HAND, CLOSE_HANDS).map { it.toHex() },
    )

    @Test fun picking() = assertEquals(
        listOf("1A 04 22 00 00 00", "1A 04 32 00 00 00", "1A 04 42 00 00 00", "1A 04 52 00 00 00"), Hand.entries.map { pickHand(it).toHex() },
    )

    @Test fun worldTime() {
        assertEquals("1A 04 38 00 00 00", turnHand(Hand.World, 25).toHex())
        assertEquals("1A 04 38 01 00 00", turnHand(Hand.World, 25, by = 1).toHex())
        assertEquals("1A 04 38 9F 05 00", turnHand(Hand.World, 25, by = -1).toHex())
        assertEquals("1A 04 39 00 00 00", handIsRight(Hand.World, 25).toHex())
    }

    @Test fun modeAndDateAreOneGear() {
        for (hand in listOf(Hand.Mode, Hand.Date)) {
            assertEquals("1A 08 48 00 00 00 58 18 00 00", turnHand(hand, 25).toHex())
            assertEquals("1A 08 48 01 00 00 58 18 00 00", turnHand(hand, 25, by = 1).toHex())
            assertEquals("1A 08 48 CF 02 00 58 17 00 00", turnHand(hand, 25, by = -1).toHex())
            assertEquals("1A 08 49 00 00 00 59 18 00 00", handIsRight(hand, 25).toHex())
        }
    }

    /** Not recorded. */
    @Test fun aroundTheEndOfTheMonth() {
        assertEquals("1A 08 48 CB 02 00 58 1E 00 00", turnHand(Hand.Mode, 1, by = -5).toHex())
        assertEquals("1A 08 48 00 00 00 58 00 00 00", turnHand(Hand.Date, 31, by = DAY_STEPS).toHex())
    }

    @Test fun theLargeHandsAreLeftToTheWatch() {
        assertEquals("1A 04 0B 00 00 00", FIND_HANDS.toHex())
        assertTrue(runCatching { turnHand(Hand.Home, 1) }.isFailure)
        assertTrue(found(hex("04 0C 00 00 00")))
        assertFalse(found(hex("04 0D 00 00 00")))
    }
}
