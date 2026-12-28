package com.kotaksempit.laras.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ValueInputTest {
    private fun ValueInput.shown(now: Int) = wheels(now).zip(picked(now)).joinToString(" ") { (w, v) -> "${w.text(v)}${w.unit}" }

    private fun ValueInput.type(vararg texts: String, now: Int) = typed(texts.toList(), now)?.let { value(it, now) }

    @Test fun hoursAndMinutesApart() {
        assertEquals("1h 05min", ALERT_TIME.shown(65))
        assertEquals(120, ALERT_TIME.value(listOf(2, 0), now = 65))
        assertEquals("1 min to 10 h", ALERT_TIME.hint)
        assertEquals(listOf(0..10, 0..59), ALERT_TIME.wheels(65).map { it.values.first()..it.values.last() })
    }

    @Test fun nothingOutOfRange() {
        assertNull(ALERT_TIME.value(listOf(0, 0), now = 65))
        assertNull(ALERT_TIME.value(listOf(10, 1), now = 65))
        assertEquals(600, ALERT_TIME.value(listOf(10, 0), now = 65))
        assertNull(lapInput(miles = false).value(listOf(0, 0), now = 10))
    }

    @Test fun typing() {
        assertEquals(120, ALERT_TIME.type("2", "00", now = 65))
        assertEquals(5, ALERT_TIME.type("0", "5", now = 65))
        assertNull("minutes left out", ALERT_TIME.type("2", "", now = 65))
        assertNull("no such minute", ALERT_TIME.type("2", "75", now = 65))
        assertNull(ALERT_TIME.type("11", "0", now = 65))
        assertEquals(12_000, STEPS_A_DAY.type("12000", now = 10_000))
        assertNull(STEPS_A_DAY.type("999999999999", now = 10_000))
        assertNull(STEPS_A_DAY.type("60000", now = 10_000))
    }

    /** The nearest one that the wheel has. */
    @Test fun typingBetweenTwoSteps() {
        assertEquals(300, energyInput(kJ = false).type("310", now = 100))
        assertEquals(11_000, STEPS_A_DAY.type("10600", now = 10_000))
        assertNull("not the least instead", energyInput(kJ = false).type("3", now = 100))
    }

    @Test fun lapsInTenths() {
        val km = lapInput(miles = false)
        assertEquals("0. 5km", km.shown(5))
        assertEquals("1. 0mi", lapInput(miles = true).shown(10))
        assertEquals(15, km.value(listOf(1, 5), now = 5))
        assertEquals(15, km.type("1", "5", now = 5))
        assertEquals("0.1 km to 99.9 km", km.hint)
    }

    @Test fun monthlyGoals() {
        val km = monthDistanceInput(miles = false)
        assertEquals("95km", km.shown(950))
        assertEquals(1200, km.type("120", now = 950))
        assertEquals("1 km to 999 km", km.hint)
        assertEquals("10h", MONTH_HOURS.shown(600))
        assertEquals(720, MONTH_HOURS.type("12", now = 600))
        assertEquals("1 h to 100 h", MONTH_HOURS.hint)
    }

    /** What was set on the watch may be finer than the wheels, or beyond them. `set` without a change must not change it. */
    @Test fun whatTheWatchHasCanStay() {
        val km = monthDistanceInput(miles = false)
        assertEquals(955, km.value(km.picked(955), now = 955))
        assertEquals(90, MONTH_HOURS.value(MONTH_HOURS.picked(90), now = 90))
        val kcal = energyInput(kJ = false)
        assertEquals(120, kcal.value(kcal.picked(120), now = 120))
        assertEquals(listOf(100, 120, 150), kcal.wheels(120).single().values.subList(1, 4))
        assertEquals(900, ALERT_TIME.value(ALERT_TIME.picked(900), now = 900))
        assertTrue(15 in ALERT_TIME.wheels(900).first().values)
    }

    @Test fun energyInTheUnitShown() {
        assertEquals("100kcal", energyInput(kJ = false).shown(100))
        assertEquals("50 kcal to 1,000 kcal", energyInput(kJ = false).hint)
        assertEquals("400kJ", energyInput(kJ = true).shown(400))
        assertEquals("200 kJ to 4,000 kJ", energyInput(kJ = true).hint)
        assertEquals("10,000steps", STEPS_A_DAY.shown(10_000))
        assertEquals("1,000 to 50,000", STEPS_A_DAY.hint)
    }

    @Test fun hoursOfTheDay() {
        assertEquals("2:00", hourInput(h24 = true).shown(2))
        assertEquals("10:00 pm", hourInput(h24 = false).shown(22))
        assertEquals(23, hourInput(h24 = true).value(listOf(23), now = 2))
        assertEquals("not set", hourInput(h24 = true).shown(255))
        assertEquals("only swiped", listOf(false), hourInput(h24 = true).wheels(2).map { it.typed })
    }

    @Test fun oneTimerOfUpToADay() {
        assertEquals("1 min to 24 h", PLAIN_TIMER.hint)
        assertEquals(listOf(24, 0), PLAIN_TIMER.picked(1440))
        assertEquals(1440, PLAIN_TIMER.value(listOf(24, 0), now = 11))
        assertEquals(null, PLAIN_TIMER.value(listOf(24, 1), now = 11))
        assertEquals(null, PLAIN_TIMER.value(listOf(0, 0), now = 11))
        assertEquals("1 h 12 min", PLAIN_TIMER.text(72))
    }

    /** 24 h could not be set before its minutes were at 00. */
    @Test fun swipedBeyondTheMostStopsThere() {
        assertEquals(listOf(24, 0), PLAIN_TIMER.swiped(listOf(24, 11), now = 11))
        assertEquals(listOf(10, 0), ALERT_TIME.swiped(listOf(10, 5), now = 65))
        assertEquals(listOf(23, 59), PLAIN_TIMER.swiped(listOf(23, 59), now = 11))
        assertEquals("on the way to a minute", listOf(0, 0), PLAIN_TIMER.swiped(listOf(0, 0), now = 11))
        assertEquals("what the watch had can stay", listOf(11, 40), ALERT_TIME.swiped(listOf(11, 40), now = 700))
    }
}
