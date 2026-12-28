package com.kotaksempit.laras.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** All values here are invented. */
class PersonTest {
    private val held = Profile(false, false, false, false, false, height = 123, weight = 45, year = 1901, month = 2, day = 3)
    private val ada = Person(false, false, heightMm = 1230, weightG = 45_000, year = 1901, month = 2, day = 3)

    private fun merged(person: Person?, last: Profile?, held: Profile, sent: Profile? = null) = mergeProfile(person, last, sent, held)!!.let { it.person to it.profile }

    @Test fun firstWatchFillsIt() = assertEquals(ada to held, merged(null, null, held))

    @Test fun firstWatchInOtherUnits() =
        assertEquals(ada.copy(heightMm = 1219, weightG = 44_906), merged(null, null, held.withFeet(true).withPounds(true)).first)

    @Test fun nothingKnownAnywhere() = assertEquals(null, mergeProfile(null, null, null, held.copy(height = 0, weight = 0)))

    @Test fun watchNeverSeenGetsAll() {
        val other = held.copy(female = true, height = 200, weight = 100, year = 1950, joules = true)
        assertEquals(ada to held.copy(joules = true), merged(ada, null, other))
    }

    @Test fun emptyWatchGetsAll() = assertEquals(ada to held, merged(ada, held, held.copy(height = 0, weight = 0, year = 0, month = 0, day = 0)))

    @Test fun unchangedStays() = assertEquals(ada to held, merged(ada, held, held))

    @Test fun changedOnTheWatch() =
        assertEquals(ada.copy(weightG = 50_000) to held.copy(weight = 50), merged(ada, held, held.copy(weight = 50)))

    @Test fun changedInTheApp() = assertEquals(ada.copy(weightG = 50_000) to held.copy(weight = 50), merged(ada.copy(weightG = 50_000), held, held))

    @Test fun changedInBothPlaces() {
        val app = ada.copy(weightG = 50_000)
        val watch = held.copy(weight = 60, rightWrist = true)
        assertEquals(app.copy(rightWrist = true) to watch.copy(weight = 50), merged(app, held, watch))
    }

    @Test fun birthDateIsOne() {
        val app = ada.copy(month = 4)
        assertEquals(app to held.copy(month = 4), merged(app, held, held.copy(month = 1, day = 31)))
    }

    @Test fun otherUnitsAreNoChange() {
        val feet = held.withFeet(true).withPounds(true)
        assertEquals(ada to feet, merged(ada, held, feet))
        assertEquals("rounded differently by the watch", ada to feet, merged(ada, held, feet.copy(height = feet.height + 1)))
        assertEquals(ada to feet, merged(ada, feet, feet))
        assertEquals("and back, exactly", ada to held, merged(ada, feet, feet.withFeet(false).withPounds(false)))
    }

    @Test fun changedInFeet() {
        val feet = held.withFeet(true)
        assertEquals(ada.copy(heightMm = 1270) to feet.copy(height = 50), merged(ada, feet, feet.copy(height = 50)))
    }

    @Test fun editInFeetKeepsTheRestExact() {
        val shown = ada.on(held.withFeet(true).withPounds(true))
        assertEquals(ada.copy(weightG = 49_895), ada.edited(shown, shown.copy(weight = 110)))
        assertEquals(ada, ada.edited(shown, shown))
    }

    @Test fun everyPoundAndInchSurvives() {
        for (lb in 45..550) {
            val watch = held.copy(pounds = true, weight = lb)
            assertEquals(watch, merged(null, null, watch).let { (p, _) -> merged(p, watch, watch) }.second)
        }
        for (inches in 40..98) {
            val watch = held.copy(feet = true, height = inches)
            assertEquals(watch, merged(null, null, watch).let { (p, _) -> merged(p, watch, watch) }.second)
        }
    }

    @Test fun onePoundMoreOnTheWatch() {
        val lb = held.copy(pounds = true, weight = 99)
        val now = lb.copy(weight = 100)
        assertEquals(ada.copy(weightG = 45_359) to now, merged(ada, lb, now))
    }

    @Test fun unitAndValueChangedTogetherOnTheWatch() {
        val feet = held.withFeet(true)
        assertEquals(ada.copy(heightMm = 1300) to held.copy(height = 130), merged(ada, feet, held.copy(height = 130)))
    }

    @Test fun sentAndArrivedButNotSeen() {
        val app = ada.copy(heightMm = 1240)
        val sent = held.copy(height = 124)
        assertEquals("nothing since", app to sent, merged(app, held, sent, sent))
        assertEquals("changed since", ada.copy(heightMm = 1300) to held.copy(height = 130), merged(app, held, held.copy(height = 130), sent))
    }

    @Test fun sentButNotArrived() {
        val app = ada.copy(heightMm = 1240)
        val sent = held.copy(height = 124)
        assertEquals(app to sent, merged(app, held, held, sent))
        assertEquals("another thing changed there", app.copy(rightWrist = true) to sent.copy(rightWrist = true), merged(app, held, held.copy(rightWrist = true), sent))
    }

    @Test fun neverPrinted() = listOf("1230", "45", "1901").forEach { assertFalse(it in "$ada") }
}
