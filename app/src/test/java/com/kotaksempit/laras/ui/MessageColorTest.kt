package com.kotaksempit.laras.ui

import com.kotaksempit.laras.GBX
import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.data.WatchSnapshot
import org.junit.Assert.assertEquals
import org.junit.Test

/** How something went is easy to read; what is only going on stays quiet. */
class MessageColorTest {
    @Test fun besideBack() {
        assertEquals(Ink.Primary, messageColor(Message("synced", Sign.Done)))
        assertEquals(Ink.Primary, messageColor(Message("sync failed", Sign.Failed)))
        assertEquals(Ink.Dim, messageColor(Message("syncing…", Sign.Going)))
        assertEquals(Ink.Dim, messageColor(Message("waiting for the watch to come in range")))
    }

    @Test fun belowTheName() {
        fun color(s: WatchSnapshot) = syncColor(WatchUiState(GBX, "GBX-100", connected = false, snapshot = s))
        assertEquals(Ink.Primary, color(WatchSnapshot(lastSyncEpochMs = 1, lastResult = "failed at time")))
        assertEquals(Ink.Primary, color(WatchSnapshot(needsRepair = true)))
        assertEquals("the usual, not a message", Ink.Muted, color(WatchSnapshot(lastSyncEpochMs = 1, lastResult = "synced")))
        assertEquals(Ink.Muted, color(WatchSnapshot()))
    }
}
