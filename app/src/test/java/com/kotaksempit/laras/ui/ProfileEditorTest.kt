package com.kotaksempit.laras.ui

import com.kotaksempit.laras.protocol.Profile
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** All values here are invented. */
class ProfileEditorTest {
    private val today = LocalDate.of(2026, 12, 23)
    private val someone = Profile(false, false, false, false, false, height = 123, weight = 45, year = 1901, month = 2, day = 3)
    private val editor = ProfileEditor(someone)

    @Test fun savesOnlyWhatWasChangedHere() = runTest {
        var stored = someone.copy(height = 124) // taken over from a watch meanwhile
        editor.edit(editor.draft.copy(rightWrist = true))
        editor.save(today) { change -> change(stored).also { stored = it } }
        assertEquals(someone.copy(height = 124, rightWrist = true), stored)
        assertEquals("124", editor.draft.height)
        assertFalse(editor.changed)
    }

    @Test fun birthDateIsChangedAsAWhole() = runTest {
        var stored = someone.copy(day = 31, month = 1)
        editor.edit(editor.draft.copy(month = "4"))
        editor.save(today) { change -> change(stored).also { stored = it } }
        assertEquals(listOf(1901, 4, 3), listOf(stored.year, stored.month, stored.day))
    }

    @Test fun warningAboutLeavingEndsWithASave() = runTest {
        editor.edit(editor.draft.copy(height = "125"))
        assertFalse(editor.back())
        assertTrue(editor.leaving)
        editor.save(today) { it(someone) }
        assertFalse(editor.leaving)
        assertTrue(editor.back())
    }

    @Test fun backTwiceDropsChanges() {
        editor.edit(editor.draft.copy(height = "125"))
        assertFalse(editor.back())
        assertTrue(editor.back())
    }

    @Test fun typingIsLeftAlone() {
        editor.show(someone.copy(weight = 46))
        assertEquals("46", editor.draft.weight)
        editor.edit(editor.draft.copy(height = "12"))
        editor.show(someone.copy(weight = 47))
        assertEquals("46" to "12", editor.draft.weight to editor.draft.height)
    }

    @Test fun impossibleValuesAreNotSaved() = runTest {
        editor.edit(editor.draft.copy(height = "12"))
        editor.save(today) { error("saved") }
        assertTrue(editor.changed)
    }

    /** The page says so for a while, in place of `save`. */
    @Test fun afterStayingBackAsksAgain() {
        val editor = ProfileEditor(NOTHING)
        editor.edit(editor.draft.copy(weight = "125"))
        assertFalse(editor.back())
        editor.stay()
        assertFalse(editor.leaving)
        assertEquals("125", editor.draft.weight)
        assertFalse(editor.back())
    }
}
