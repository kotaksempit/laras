package com.kotaksempit.laras.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** The pages of the watches go round without an end. */
class RoundTest {
    @Test fun theShorterWayRound() {
        assertEquals(101, nearestPage(from = 100, to = 1, count = 4)) // 100 is the first of four
        assertEquals("back past the first", 99, nearestPage(from = 100, to = 3, count = 4))
        assertEquals("on past the last", 104, nearestPage(from = 103, to = 0, count = 4))
        assertEquals(100, nearestPage(from = 100, to = 0, count = 4))
    }

    /** As in the list, where both ways are as long. */
    @Test fun ofTwoTheSecondIsToTheRight() {
        assertEquals(101, nearestPage(from = 100, to = 1, count = 2))
        assertEquals(100, nearestPage(from = 101, to = 0, count = 2))
        assertEquals(102, nearestPage(from = 100, to = 2, count = 4))
        assertEquals(100, nearestPage(from = 102, to = 0, count = 4))
    }
}
