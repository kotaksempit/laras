package com.kotaksempit.laras.protocol

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class WatchModelTest {
    /** The GBX-100 has a fifth slot, which its own menu does not show. */
    @Test fun alarmsToShow() = org.junit.Assert.assertEquals(listOf(1, 4), listOf(WatchModel.MTG_B4000, WatchModel.GBX_100).map { it.alarms })

    @Test fun namePatterns() {
        assertTrue(WatchModel.GBX_100.namePattern.matcher("CASIO GBX-100").matches())
        assertFalse(WatchModel.GBX_100.namePattern.matcher("CASIO MTG-B4000").matches())
        assertTrue(WatchModel.MTG_B4000.namePattern.matcher("casio mtg-b4000").matches())
    }

    @Test fun modelIsRecognisedFromTheAdvertisedName() {
        assertEquals(WatchModel.MTG_B4000, WatchModel.fromName("CASIO MTG-B4000"))
        assertEquals(WatchModel.GBX_100, WatchModel.fromName("casio gbx-100"))
        assertEquals(null, WatchModel.fromName("CASIO GW-B5600"))
        assertEquals(null, WatchModel.fromName(null))
    }
}
