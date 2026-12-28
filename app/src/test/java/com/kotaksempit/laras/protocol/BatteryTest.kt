package com.kotaksempit.laras.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BatteryTest {
    private val mtg = WatchModel.MTG_B4000.battery!!

    /** 18 was three bars in Casio's app on 2026-12-25; the rest is not seen yet. */
    @Test fun bars() = assertEquals(
        mapOf(12 to 1, 13 to 1, 14 to 1, 15 to 1, 17 to 2, 18 to 3, 19 to 4, 20 to 5),
        (12..20).filter { it != 16 }.associateWith { mtg.bars(it) },
    )

    @Test fun otherValuesMeanNothing() = listOf(0, 6, 11, 16, 21, 255).forEach { assertNull("$it", mtg.bars(it)) }

    @Test fun lowIsWhenItAsksToBeCharged() = assertEquals(listOf(12, 13, 14), (12..20).filter { mtg.isLow(it) })

    @Test fun noScaleForTheGbx() = assertNull(WatchModel.GBX_100.battery)
}
