package com.kotaksempit.laras.ui

import com.kotaksempit.laras.protocol.WatchModel
import com.kotaksempit.laras.protocol.WatchModel.GBX_100
import com.kotaksempit.laras.protocol.WatchModel.MTG_B4000
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectTextTest {
    @Test fun aWatchThatConnectsByItsButtonSaysWhichOne() =
        assertEquals("to connect, hold C (bottom left button) for 3 seconds", notConnectedHint(MTG_B4000))

    @Test fun aWatchThatConnectsByItselfNamesNoButton() =
        assertEquals("waiting for the watch to come in range", notConnectedHint(GBX_100))

    @Test fun pairing() {
        assertEquals("hold C (bottom left button) for 3 seconds", pairStep(MTG_B4000))
        assertEquals("hold A (top left button) for 2 seconds. choose PAIRING, then CONNECT: up with A, down with C (bottom left), choose with B (top right)", pairStep(GBX_100))
    }

    @Test fun everyButtonHasItsPlace() = WatchModel.entries.forEach { assertTrue(it.name, Regex("""hold [A-E] \(.+ button\)""").containsMatchIn(pairStep(it))) }
}
