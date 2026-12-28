package com.kotaksempit.laras.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RingTonesTest {
    @Test fun theChosenOneIfItIsStillThere() {
        assertEquals("chosen", soundToRing("chosen", listOf("ring", "alarm")) { true })
        assertEquals("ring", soundToRing(null, listOf("ring", "alarm")) { true })
        assertEquals("ring", soundToRing("chosen", listOf("ring", "alarm")) { it != "chosen" })
    }

    /** The phone's own are not opened first: one in the owner's files may ring all the same. */
    @Test fun thePhonesOwnAreTakenAsTheyAre() {
        assertEquals("alarm", soundToRing("chosen", listOf(null, "alarm")) { false })
        assertNull(soundToRing("chosen", listOf(null, null)) { false })
    }

    @Test fun byNameAndEachOnce() {
        val all = listOf(RingTone("u3", "beep"), RingTone("u1", "Asteroid"), RingTone("u2", "Aurora"), RingTone("u4", "Aurora"), RingTone("u5", " "))
        assertEquals(listOf("Asteroid", "Aurora", "beep"), inOrder(all).map { it.name })
    }
}
