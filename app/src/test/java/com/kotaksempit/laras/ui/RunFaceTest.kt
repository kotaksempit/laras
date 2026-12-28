package com.kotaksempit.laras.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RunFaceTest {
    @Test fun aPlaceShowsAnExampleOfItsItem() {
        assertEquals(FaceExample("SPLIT TIME", "1:00'25", "", small = "1:00'25\""), faceExample(0, Units(miles = false)))
        assertEquals(FaceExample("AVG.PACE", "05'48\"", "/km"), faceExample(6, Units(miles = false)))
        assertEquals(FaceExample("CALORIES", "257", "kcal"), faceExample(9, Units(miles = false)))
    }

    /** As photographed on the owner's watch, 2026-12-24. */
    @Test fun timesAndDatesAreWrittenLikeOnTheWatch() {
        assertEquals("10:58 36", faceExample(0x12, Units(miles = false)).value)
        assertEquals("12.24", faceExample(0x13, Units(miles = false)).value)
    }

    @Test fun onlyTheSmallTimesOfARunHaveASecondsMark() {
        assertEquals("1:00'25" to "1:00'25\"", faceExample(0, Units(miles = false)).let { it.value to it.small })
        assertEquals("0:12'53" to "0:12'53\"", faceExample(3, Units(miles = false)).let { it.value to it.small })
        assertEquals("05'31\"" to "05'31\"", faceExample(2, Units(miles = false)).let { it.value to it.small })
        assertEquals("10:58 36", faceExample(0x12, Units(miles = false)).small)
    }

    @Test fun unitsFollowTheDistanceSetting() {
        assertEquals("mi", faceExample(1, Units(miles = true)).unit)
        assertEquals("/mi", faceExample(5, Units(miles = true)).unit)
        assertEquals("mi/h", faceExample(7, Units(miles = true)).unit)
        assertEquals("kcal", faceExample(9, Units(miles = true)).unit)
    }

    @Test fun everyItemHasAnExample() {
        FACE_ITEMS.keys.forEach { assertTrue("$it", faceExample(it, Units(miles = false)).value != "–") }
    }

    @Test fun unknownItemsAreLeftOpen() {
        assertEquals(FaceExample("", "–", ""), faceExample(null, Units(miles = false)))
        assertEquals(FaceExample("OTHER", "–", ""), faceExample(99, Units(miles = false)))
    }
}
