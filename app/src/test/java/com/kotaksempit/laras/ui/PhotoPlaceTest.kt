package com.kotaksempit.laras.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoPlaceTest {
    /** Two thirds of the watch on the right half of the screen, in the middle from top to bottom. */
    @Test fun twoThirdsOnHalfTheWidth() {
        val p = photoPlace(400f, 900f, aspect = 0.75f)
        assertEquals(300f, p.width, 0.01f)
        assertEquals(400f, p.height, 0.01f)
        assertEquals(200f, p.x, 0.01f)
        assertEquals(250f, p.y, 0.01f)
    }

    @Test fun keepsItsShapeOnAWideScreen() {
        val p = photoPlace(1000f, 500f, aspect = 0.75f)
        assertEquals(400f, p.height, 0.01f)
        assertEquals(300f, p.width, 0.01f)
        assertEquals("as much of it in view", 800f, p.x, 0.01f)
        assertEquals(50f, p.y, 0.01f)
    }
}
