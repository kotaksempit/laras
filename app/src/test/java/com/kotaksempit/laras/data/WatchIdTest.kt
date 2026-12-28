package com.kotaksempit.laras.data

import com.kotaksempit.laras.protocol.WatchModel
import com.kotaksempit.laras.protocol.WatchModel.GBX_100
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchIdTest {
    /** Under these names the data of the watches paired so far is stored. */
    @Test fun keysOfTheFirstAreTheModels() = WatchModel.entries.forEach { assertEquals(it.name, WatchId(it).key) }

    @Test fun keyAndBack() {
        val second = WatchId(GBX_100, 2)
        assertEquals("GBX_100-2", second.key)
        assertEquals("gbx2", second.tag)
        assertEquals("gbx", WatchId(GBX_100).tag)
        listOf(WatchId(GBX_100), second, WatchId(WatchModel.MTG_B4000, 12)).forEach { assertEquals(it, WatchId.of(it.key)) }
        listOf(null, "", "X", "X-2", "GBX_100-1", "GBX_100-0", "GBX_100-x", "GBX_100-", "GBX_100-02").forEach { assertNull(it, WatchId.of(it)) }
    }

    @Test fun runsHaveAFolderForEachWatch() {
        assertEquals(listOf("runs", "runs-GBX_100-2"), listOf(1, 2).map { WatchId(GBX_100, it).runFolder })
    }
}
