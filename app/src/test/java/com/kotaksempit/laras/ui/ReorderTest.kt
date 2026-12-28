package com.kotaksempit.laras.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ReorderTest {
    @Test fun aRowIsDroppedWhereItCoversMoreThanHalfOfAnother() {
        assertEquals(listOf(1, 1, 2, 3), listOf(0f, 49f, 51f, 160f).map { dropIndex(1, it, rowHeight = 100, count = 5) })
        assertEquals(listOf(1, 0), listOf(-49f, -51f).map { dropIndex(1, it, rowHeight = 100, count = 5) })
    }

    @Test fun aRowStaysInItsList() {
        assertEquals(4, dropIndex(1, 9000f, rowHeight = 100, count = 5))
        assertEquals(0, dropIndex(1, -9000f, rowHeight = 100, count = 5))
        assertEquals("not measured yet", 1, dropIndex(1, 30f, rowHeight = 0, count = 5))
    }

    @Test fun theRowsBetweenMakeRoom() {
        assertEquals(listOf(0, 0, -1, -1, 0), (0..4).map { rowsAside(it, from = 1, to = 3) })
        assertEquals(listOf(1, 1, 1, 0, 0), (0..4).map { rowsAside(it, from = 3, to = 0) })
        assertEquals(listOf(0, 0, 0), (0..2).map { rowsAside(it, from = 1, to = 1) })
    }

    @Test fun movedKeepsTheOrderOfTheOthers() {
        assertEquals(listOf("b", "c", "a", "d"), listOf("a", "b", "c", "d").moved(0, 2))
        assertEquals(listOf("d", "a", "b", "c"), listOf("a", "b", "c", "d").moved(3, 0))
    }
}
