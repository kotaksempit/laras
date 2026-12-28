package com.kotaksempit.laras.ui

import com.kotaksempit.laras.update.Release
import com.kotaksempit.laras.update.UpdateState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateTextTest {
    private val release = Release("0.2.0", 2_000, "New.", "", 32_043_787, "")

    @Test fun theRowSaysWhatIsKnown() {
        assertEquals("laras asks github once a day", updateNote(UpdateState.Unknown))
        assertEquals("asking github…", updateNote(UpdateState.Checking))
        assertEquals("this is the newest version", updateNote(UpdateState.UpToDate))
        assertEquals("github did not answer. try again later", updateNote(UpdateState.NoAnswer))
        assertEquals("version 0.2.0 is there", updateNote(UpdateState.Offered(release)))
    }

    @Test fun thePanelSaysHowFarItIs() {
        assertEquals("you have 0.1.0", updateLine(UpdateState.Offered(release), "0.1.0"))
        assertEquals("downloading, 16 of 32 MB", updateLine(UpdateState.Loading(release, 16_400_000), "0.1.0"))
        assertEquals("downloaded. android asks you before it installs it", updateLine(UpdateState.Ready(release, File("a")), "0.1.0"))
        assertEquals("downloaded. install it after your run", updateLine(UpdateState.Ready(release, File("a"), held = true), "0.1.0"))
        assertEquals("the update did not work. try again", updateLine(UpdateState.Failed(release), "0.1.0"))
        assertEquals(
            "android wants to know first whether laras may install its updates. turn that on, then come back",
            updateLine(UpdateState.Allow(release), "0.1.0"),
        )
    }
}
