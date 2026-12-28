package com.kotaksempit.laras.ui

import com.kotaksempit.laras.sync.MessageRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationTextTest {
    private val on = Alerting(2, 0x1FFF)
    private val off = Alerting(0, 0x1FFF)

    @Test fun apps() = assertEquals(
        listOf("all", "all but 2", "none", "only 1"),
        listOf(MessageRules(), MessageRules(except = setOf("a", "b")), MessageRules(apps = false), MessageRules(apps = false, except = setOf("a"))).map(::appsText),
    )

    @Test fun oneKindOffKeepsTheOthers() {
        val a = on.with(AlertKind.Times, false)
        assertEquals(Alerting(1, 0x1FFF and 0x18.inv()), a)
        assertEquals(AlertKind.entries - AlertKind.Times, AlertKind.entries.filter(a::isOn))
        assertFalse(a.all)
        assertEquals("on again", on, a.with(AlertKind.Times, true))
    }

    /** The mask is left over from another time while all is off. */
    @Test fun oneKindOnAfterAllWasOff() {
        val a = off.with(AlertKind.Calls, true)
        assertEquals(1, a.mode)
        assertEquals(listOf(AlertKind.Calls), AlertKind.entries.filter(a::isOn))
        assertEquals("nothing left on", 0, a.with(AlertKind.Calls, false).mode)
        assertEquals(emptyList<AlertKind>(), AlertKind.entries.filter(off::isOn))
    }

    @Test fun everything() {
        assertTrue(on.all)
        assertEquals(2, off.withAll(true).mode)
        assertEquals(0, on.withAll(false).mode)
        assertTrue("those not listed do not matter", Alerting(1, AlertKind.entries.sumOf { it.bits }).all)
        assertEquals("one of the two times", false, Alerting(1, 0x08).isOn(AlertKind.Times))
    }

    @Test fun summary() {
        assertEquals("on", alertingText(on, on))
        assertEquals("off", alertingText(off, off))
        assertEquals("sound", alertingText(on, off))
        assertEquals("vibration", alertingText(off, on))
        assertEquals("custom", alertingText(on.with(AlertKind.Calls, false), on))
        assertNull(alertingText(on, null))
    }

    @Test fun onWatch() {
        assertEquals(listOf("none", "1 message", "4 messages"), listOf(0, 1, 4).map { onWatchText(it, 0) })
        assertEquals("clearing", onWatchText(0, 3))
        assertEquals("a new one came meanwhile", "clearing", onWatchText(1, 3))
    }

    @Test fun search() {
        val apps = listOf("Gmail", "Google Maps", "Samsung Mail", "Mail").map { PhoneApp(it, it) }
        assertEquals(listOf("Samsung Mail", "Mail", "Gmail"), matching(apps, " mail").map { it.name })
        assertEquals(apps, matching(apps, " "))
    }

    @Test fun scripts() {
        assertEquals(listOf(3, 2, 1, 0), scriptOrder(listOf(2, 1, 0, 3), 3))
        assertEquals(listOf(2, 1, 0, 3), scriptOrder(listOf(2, 1, 0, 3), 2))
        assertEquals("each once", listOf(1, 0, 2, 3), scriptOrder(listOf(0, 0, 0, 0), 1))
    }
}
