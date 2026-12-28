package com.kotaksempit.laras.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OutlineTest {
    private fun traced(vararg rows: String) =
        edge(rows.joinToString("").map { if (it == '#') 0xFF shl 24 else 0 }.toIntArray(), rows[0].length)

    @Test fun goesOnceAroundTheShape() = assertEquals(
        listOf(1 to 1, 2 to 1, 3 to 1, 3 to 2, 2 to 2, 1 to 2),
        traced(
            "....",
            ".##.",
            "....",
        ),
    )

    @Test fun followsNotchesAndTheBorderOfThePicture() = assertEquals(
        listOf(0 to 0, 1 to 0, 1 to 1, 2 to 1, 2 to 0, 3 to 0, 3 to 1, 3 to 2, 2 to 2, 1 to 2, 0 to 2, 0 to 1),
        traced(
            "#.#",
            "###",
        ),
    )

    /** A speck beside the watch, and what shows through a band, are not its outline. */
    @Test fun takesTheLongestEdge() {
        val points = traced(
            "#......",
            "..#####",
            "..#...#",
            "..#...#",
            "..#####",
        )
        assertEquals(18, points.size)
        assertEquals(2 to 1, points.first())
    }

    @Test fun nothingInAnEmptyPicture() = assertTrue(traced("...", "...").isEmpty())

    @Test fun smoothingKeepsThePlaceAndTakesTheSteps() {
        val stairs = (0 until 20).flatMap { listOf(it to it, it + 1 to it) } + listOf(20 to 20, 0 to 20)
        val smooth = smoothed(stairs, 2)
        assertEquals(stairs.size, smooth.size)
        val (x, y) = smooth[20]
        assertEquals(0.5f, x - y, 0.15f)
    }
}
