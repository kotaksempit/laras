package com.kotaksempit.laras.ui

import com.kotaksempit.laras.data.Run
import com.kotaksempit.laras.data.ShownDistance
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId

class RunFormatTest {
    private val kl = ZoneId.of("Asia/Kuala_Lumpur")
    private val run = Run(start = 1_797_999_672, end = 1_797_999_875, durationS = 180, km = 0.1086, paceS = 1657, kcal = 4, cadence = 84)

    @Test fun distances() {
        assertEquals("0.10 km", kmText(0.1086, miles = false))
        assertEquals("4.20 km", kmText(4.2, miles = false))
        assertEquals("4.20 km", kmText(4.2f.toDouble(), miles = false)) // the watch stores it slightly below
        assertEquals("0.29 km", kmText(0.29, miles = false))
        assertEquals("1,234.50 km", kmText(1234.5, miles = false))
        assertEquals("0.00 km", kmText(0.001, miles = false))
    }

    @Test fun durations() {
        assertEquals("0:05", durationText(5))
        assertEquals("3:00", durationText(180))
        assertEquals("59:59", durationText(3599))
        assertEquals("1:02:03", durationText(3723))
    }

    @Test fun paces() {
        assertEquals("27'37\"", paceText(1657, miles = false))
        assertEquals("5'05\"", paceText(305, miles = false))
    }

    /** The owner's watch shows no pace for a run it stored with 254 minutes per km. */
    @Test fun paceTooSlowToMeanAnythingIsLeftOut() {
        val slow = run.copy(paceS = 15240)
        assertEquals("0.10 km · 3:00", runSummary(slow, ShownDistance(0.1086, byPhone = false), Units()))
        assertEquals("0.01 km · 3:00", runSummary(slow, ShownDistance(0.01, byPhone = true), Units()))
        assertEquals("0.10 km · 3:00 · 99'59\"", runSummary(run.copy(paceS = 5999), ShownDistance(0.1086, byPhone = false), Units()))
    }

    @Test fun titleUsesThePhonesZone() {
        assertEquals("wed 23 dec · 12:21", runTitle(run, kl, h24 = true))
        assertEquals("wed 23 dec · 04:21", runTitle(run, ZoneId.of("UTC"), h24 = true))
    }

    @Test fun summaryLeavesOutWhatIsMissing() {
        assertEquals("0.10 km · 3:00 · 27'37\"", runSummary(run, ShownDistance(0.1086, byPhone = false), Units()))
        assertEquals("3:00", runSummary(run.copy(km = null, paceS = null), null, Units()))
        // The watch's pace belongs to the watch's distance.
        assertEquals("1.00 km · 3:00 · 3'00\"", runSummary(run, ShownDistance(1.0, byPhone = true), Units()))
    }

    @Test fun detailLines() {
        assertEquals(listOf("3:00 · 27'37\" /km", "4 kcal · 84 spm"), runDetails(run, ShownDistance(0.1086, byPhone = false), Units()))
        assertEquals(listOf("3:00", "76 spm"), runDetails(run.copy(km = null, paceS = null, kcal = null, cadence = 76), null, Units()))
        assertEquals(listOf("3:00"), runDetails(run.copy(km = null, paceS = null, kcal = null, cadence = null), null, Units()))
    }

    @Test fun inMiles() {
        val miles = Units(miles = true)
        assertEquals("0.06 mi", kmText(0.1086, miles = true)) // 0.0675, cut off
        assertEquals("1.00 mi", kmText(1.609344, miles = true))
        assertEquals("44'27\"", paceText(1657, miles = true))
        assertEquals("0.06 mi · 3:00 · 44'27\"", runSummary(run, ShownDistance(0.1086, byPhone = false), miles))
        assertEquals(listOf("3:00 · 44'27\" /mi", "4 kcal · 84 spm"), runDetails(run, ShownDistance(0.1086, byPhone = false), miles))
    }

    @Test fun energyInKilojoules() {
        assertEquals("4 kcal", energyText(4, kJ = false))
        assertEquals("17 kJ", energyText(4, kJ = true))
        assertEquals("1,075 kJ", energyText(257, kJ = true))
    }

    @Test fun titleWithHalvesOfTheDay() = assertEquals("wed 23 dec · 12:21 pm", runTitle(run, kl, h24 = false))
}
