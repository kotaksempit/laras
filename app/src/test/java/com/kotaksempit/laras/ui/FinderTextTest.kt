package com.kotaksempit.laras.ui

import com.kotaksempit.laras.protocol.WatchModel
import com.kotaksempit.laras.service.RingTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FinderTextTest {
    private val tones = listOf(RingTone("content://a/1", "Asteroid"), RingTone("content://a/2", "Homecoming"))

    @Test fun theStepsAreThoseOfTheWatch() {
        assertEquals(
            listOf("disconnect the watch", "hold B (bottom right button) for about 4 seconds", "to stop it, press any button on the watch"),
            finderSteps(WatchModel.MTG_B4000).map { it.first },
        )
        assertEquals(
            listOf("hold A (top left button) for 2 seconds", "choose PHONE FINDER, then EXECUTE", "to stop it, press any button on the watch"),
            finderSteps(WatchModel.GBX_100).map { it.first },
        )
        WatchModel.entries.forEach { model -> assertTrue(finderSteps(model).all { it.second.isNotEmpty() }) }
    }

    @Test fun nameOfTheTone() {
        assertEquals("Asteroid", toneName("content://a/1", tones, phones = "Homecoming"))
        assertEquals("nothing chosen", "Homecoming", toneName(null, tones, phones = "Homecoming"))
        assertEquals("no longer on the phone", "Homecoming", toneName("content://a/9", tones, phones = "Homecoming"))
        assertEquals("the phone has none", "the phone's", toneName(null, tones, phones = null))
    }
}
