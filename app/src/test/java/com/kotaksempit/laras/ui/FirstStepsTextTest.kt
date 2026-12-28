package com.kotaksempit.laras.ui

import com.kotaksempit.laras.protocol.WatchModel
import org.junit.Assert.assertEquals
import org.junit.Test

class FirstStepsTextTest {
    @Test fun whatTheAppDoesForEachModel() {
        assertEquals("time, alarms, timers, tide, steps, runs and notifications", modelDoes(WatchModel.GBX_100))
        assertEquals("time, alarm, timer, status and hands", modelDoes(WatchModel.MTG_B4000))
    }

    @Test fun whereTheNumbersComeFrom() {
        assertEquals("this is what your GBX-100 has now. change what is not right", aboutNote("GBX-100", given = true))
        assertEquals("your GBX-100 does not know you yet. fill in everything", aboutNote("GBX-100", given = false))
        assertEquals("your GBX-100 is asked what it knows about you", aboutNote("GBX-100", given = null))
    }
}
