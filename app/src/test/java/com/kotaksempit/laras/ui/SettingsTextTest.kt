package com.kotaksempit.laras.ui

import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.MTG
import com.kotaksempit.laras.GBX2
import com.kotaksempit.laras.GBX
import com.kotaksempit.laras.health.HealthStatus
import com.kotaksempit.laras.protocol.WatchModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class SettingsTextTest {
    @Test fun healthSaysWhatIsSent() {
        fun note(steps: Boolean, runs: Boolean, hint: String? = null) = healthNote(HealthStatus.Ready, steps, runs, hint)
        assertEquals("steps and runs are sent", note(steps = true, runs = true))
        assertEquals("only steps are sent", note(steps = true, runs = false))
        assertEquals("only runs are sent", note(steps = false, runs = true))
        assertEquals("shares steps and runs with other health apps", note(steps = false, runs = false))
        assertEquals("only steps are sent\nnot allowed", note(steps = true, runs = false, hint = "not allowed"))
        assertEquals("sent ones stay", note(steps = false, runs = false, hint = "sent ones stay"))
    }

    @Test fun healthConnectMayBeMissing() {
        assertEquals("health connect needs an update", healthNote(HealthStatus.NeedsUpdate, steps = true, runs = true, hint = null))
        assertEquals("health connect is not on this phone", healthNote(HealthStatus.Missing, steps = false, runs = false, hint = null))
    }

    @Test fun autoSyncDependsOnTheWatch() {
        assertEquals("corrects the watch's time every 6 hours", autoSyncNote(WatchModel.GBX_100, waiting = false))
        assertEquals("the watch connects by itself 4 times a day", autoSyncNote(WatchModel.MTG_B4000, waiting = false))
        assertEquals("applies next time you press the watch's button", autoSyncNote(WatchModel.MTG_B4000, waiting = true))
    }

    @Test fun forgettingSaysWhatStays() {
        assertEquals("removes it from this app. its steps and runs come back when you add it again", forgetNote(WatchModel.GBX_100, needsRepair = false))
        assertEquals("removes it from this app", forgetNote(WatchModel.MTG_B4000, needsRepair = false))
        assertEquals("it was paired with another app. remove it here, then add it again", forgetNote(WatchModel.GBX_100, needsRepair = true))
    }

    @Test fun aboutThisApp() {
        val rows = aboutRows("0.1", LocalDate.parse("2026-12-24"), "17", 37, "samsung", "SM-F971B", listOf("GBX-100", "MTG-B4000"))
        assertEquals(
            listOf(
                "version" to "0.1", "updated" to "24 dec 2026", "android" to "17 (api 37)", "phone" to "samsung SM-F971B",
                "watches" to "GBX-100, MTG-B4000",
            ),
            rows,
        )
        assertEquals("Laras\nversion: 0.1\nupdated: 24 dec 2026", aboutText("Laras", rows.take(2)))
    }

    @Test fun oneWatchOrNone() {
        fun last(watches: List<String>) = aboutRows("0.1", LocalDate.parse("2026-12-24"), "17", 37, "Google", "Google Pixel 9", watches).takeLast(2)
        assertEquals(listOf("phone" to "Google Pixel 9", "watch" to "GBX-100"), last(listOf("GBX-100")))
        assertEquals("each model once", "watches" to "GBX-100, MTG-B4000", last(listOf("GBX-100", "GBX-100", "MTG-B4000")).last())
        assertEquals("watch" to "GBX-100", last(listOf("GBX-100", "GBX-100")).last())
        assertEquals("phone" to "Google Pixel 9", last(emptyList()).last()) // the maker is not named twice
    }

    @Test fun licenseTextsAreInTheApp() {
        LICENSE_FILES.forEach { assertTrue(it, File("src/main/assets/$it").length() > 1000) }
    }

    @Test fun fixedLinesAreJoinedIntoParagraphs() {
        assertEquals(
            "Copyright somebody\n\nThis is one paragraph.\n\n* first, on two lines\n\n* second\n\nTITLE 1.1\n\nPREAMBLE\n\nThe goals\n\nTHE FONT IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND",
            reflow("Copyright somebody\r\n\n  This is one\nparagraph.\n   \n    * first, on\ntwo lines\n    * second\n\n--------\nTITLE 1.1\n--------\n\nPREAMBLE\nThe goals\n\nTHE FONT IS PROVIDED \"AS IS\", WITHOUT WARRANTY\nOF ANY KIND\n"),
        )
    }

    @Test fun sharedSettingsAreShownByAWatchThatHasThem() {
        val mtg = WatchUiState(MTG)
        val gbx = WatchUiState(GBX)
        val near = WatchUiState(GBX2, connected = true)
        assertEquals("the one on the screen", gbx, sharedFrom(listOf(mtg, gbx, near), gbx))
        assertEquals("one in reach", near, sharedFrom(listOf(mtg, gbx, near), mtg))
        assertEquals(gbx, sharedFrom(listOf(mtg, gbx), mtg))
        assertEquals(null, sharedFrom(listOf(mtg), mtg))
    }

    @Test fun whatThePageOfAWatchHas() {
        assertEquals("name, picture, display, sound, notifications and phone finder", watchPageNote(WatchModel.GBX_100))
        assertEquals("name, picture, light, sound, connection, phone finder and hands", watchPageNote(WatchModel.MTG_B4000))
    }
}
