package com.kotaksempit.laras.ui

import com.kotaksempit.laras.data.WatchSnapshot
import com.kotaksempit.laras.protocol.Hand
import com.kotaksempit.laras.protocol.SummerTime
import com.kotaksempit.laras.protocol.WatchModel.MTG_B4000
import com.kotaksempit.laras.protocol.Zones
import com.kotaksempit.laras.sync.HandStep
import com.kotaksempit.laras.zone.testTables
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId

class HandTextTest {
    @Test fun moves() {
        assertEquals(listOf(-10, -1, 1, 10), handMoves(Hand.World).map { it.steps })
        assertEquals(listOf("−5", "−1", "+1", "+5"), handMoves(Hand.Mode).map { it.label })
        assertEquals(listOf(-720, -60, 60, 720), handMoves(Hand.Date).map { it.steps })
        assertEquals("the watch does that", 0, handMoves(Hand.Home).size)
        Hand.entries.forEach { h -> assertEquals("both ways alike", 0, handMoves(h).sumOf { it.steps }) }
    }

    @Test fun messages() {
        fun text(step: HandStep?, connected: Boolean) = handMessage(step, connected, MTG_B4000)?.text
        assertEquals("to connect, hold C (bottom left button) for 3 seconds", text(null, connected = false))
        assertEquals("the watch puts its hands back by itself", "to connect, hold C (bottom left button) for 3 seconds", text(HandStep.Lost, connected = false))
        assertEquals("moving…", text(HandStep.Moving, connected = true))
        assertEquals(Sign.Failed, handMessage(HandStep.Lost, true, MTG_B4000)?.sign)
        listOf(HandStep.Ready, HandStep.Found, HandStep.NotFound, null).forEach { assertNull(text(it, connected = true)) }
    }

    @Test fun theDateIsThatOfTheMainDial() {
        val kl = ZoneId.of("Asia/Kuala_Lumpur")
        fun clock(swapped: Boolean) = mainClock(testTables, WatchSnapshot(zones = Zones(30277, 309, swapped, SummerTime.Auto, SummerTime.Auto)), kl)
        assertEquals(kl, clock(false))
        assertEquals(testTables.clockOf(309, SummerTime.Auto), clock(true))
        assertEquals(kl, mainClock(testTables, WatchSnapshot(), kl))
    }
}
