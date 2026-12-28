package com.kotaksempit.laras.ui

import com.kotaksempit.laras.protocol.Profile
import com.kotaksempit.laras.protocol.WatchModel
import com.kotaksempit.laras.protocol.WatchModel.GBX_100
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** Profiles here are invented. */
class SettingFormatTest {
    private val today = LocalDate.of(2026, 12, 23)
    private val someone = Profile(false, false, false, false, false, height = 123, weight = 45, year = 1901, month = 2, day = 3)

    @Test fun hours() {
        assertEquals("2:00", hourText(2, h24 = true))
        assertEquals("not set", hourText(255, h24 = true))
    }

    @Test fun texts() {
        assertEquals("0.5 km", lapText(5, miles = false))
        assertEquals("1 km", lapText(10, miles = false))
        assertEquals("1.5 km", lapText(15, miles = false))
        assertEquals("of 10,000 · ", goalLine(10_000))
        assertEquals("", goalLine(null))
        assertEquals("", goalLine(0))
    }

    @Test fun messages() {
        fun message(
            waiting: Boolean = false, connected: Boolean = true, notKept: Boolean = false, known: Boolean = true, busy: Boolean = false, asked: Boolean = false,
        ) = settingMessage(waiting, connected, notKept, known, busy, GBX_100, asked)
        assertEquals(null, message())
        assertEquals(null, message(connected = false))
        assertEquals(null, message(busy = true))
        assertEquals(Message("sending…", Sign.Going), message(waiting = true))
        assertEquals(Message("sending…", Sign.Going), message(waiting = true, asked = true)) // not over yet
        assertEquals(Message("leave the settings on the watch first, then it goes out", Sign.Going), message(waiting = true, busy = true))
        assertEquals(Message("goes to the watch once it is in range"), message(waiting = true, connected = false))
        assertEquals(Message("goes to the watch once it is in range"), message(waiting = true, connected = false, busy = true))
        assertEquals(Message("saved on the watch", Sign.Done), message(asked = true))
        assertEquals(Message("saved on the watch", Sign.Done), message(asked = true, connected = false)) // gone right after
        assertEquals(Message("the watch did not keep that", Sign.Failed), message(notKept = true))
        assertEquals(Message("the watch did not keep that", Sign.Failed), message(notKept = true, asked = true))
        assertEquals(Message("reading…", Sign.Going), message(known = false))
        assertEquals(Message(notConnectedHint(GBX_100)), message(known = false, connected = false))
    }

    @Test fun draftAndBack() {
        assertEquals(ProfileDraft("123", "", "45", "3", "2", "1901", female = false, rightWrist = false), profileDraft(someone))
        assertEquals(someone, parseProfile(profileDraft(someone), someone, today))
        val feet = someone.copy(feet = true, pounds = true, height = 50, weight = 99, female = true)
        assertEquals("4" to "2", profileDraft(feet).let { it.height to it.inches })
        assertEquals(feet, parseProfile(profileDraft(feet), feet, today))
    }

    @Test fun neverGivenIsEmpty() {
        val d = profileDraft(someone.copy(height = 0, weight = 0, year = 0, month = 0, day = 0))
        assertEquals(listOf("", "", "", "", "", ""), listOf(d.height, d.inches, d.weight, d.day, d.month, d.year))
        assertEquals(null, parseProfile(d, someone, today))
    }

    @Test fun impossibleValuesCannotBeSaved() {
        val d = profileDraft(someone)
        fun ok(d: ProfileDraft, from: Profile = someone) = parseProfile(d, from, today) != null
        assertEquals(false, ok(d.copy(day = "29", month = "2", year = "2001")))
        assertEquals(true, ok(d.copy(day = "29", month = "2", year = "2000")))
        assertEquals(false, ok(d.copy(day = "31", month = "4")))
        assertEquals(false, ok(d.copy(day = "24", month = "12", year = "2026")))
        assertEquals(false, ok(d.copy(year = "1899")))
        assertEquals(false, ok(d.copy(height = "99")))
        assertEquals(false, ok(d.copy(height = "251")))
        assertEquals(false, ok(d.copy(weight = "19")))
        assertEquals(false, ok(d.copy(weight = "251")))
        assertEquals(false, ok(d.copy(height = "4", inches = "12"), someone.copy(feet = true)))
        assertEquals(false, ok(d.copy(height = "4", inches = "", weight = "99"), someone.copy(feet = true, pounds = true)))
    }

    @Test fun typedValuesFollowTheUnits() {
        val typed = profileDraft(someone)
        val feet = typed.inUnits(from = false, to = true)
        assertEquals(listOf("4", "0", "99"), listOf(feet.height, feet.inches, feet.weight))
        val back = feet.inUnits(from = true, to = false)
        assertEquals(listOf("122", "", "45"), listOf(back.height, back.inches, back.weight))
        assertEquals(typed, typed.inUnits(from = false, to = false))
        val empty = typed.copy(height = "", weight = "").inUnits(from = false, to = true)
        assertEquals(listOf("", "", ""), listOf(empty.height, empty.inches, empty.weight))
        assertEquals("1901", feet.year)
    }

    @Test fun switchingUnitsBackRestoresWhatWasTyped() {
        val typed = profileDraft(someone.copy(height = 176))
        val there = Switched(typed, null, toImperial = true)
        assertEquals("5" to "9", there.draft.height to there.draft.inches)
        val back = Switched(there.draft.copy(year = "1902"), there, toImperial = false)
        assertEquals(listOf("176", "", "45", "1902"), back.draft.let { listOf(it.height, it.inches, it.weight, it.year) })
        val edited = Switched(there.draft.copy(inches = "8"), there, toImperial = false)
        assertEquals("173" to "45", edited.draft.height to edited.draft.weight)
    }

    @Test fun runFace() {
        assertEquals("split time · distance · pace", listOf(0, 1, 2).joinToString(" · ", transform = ::faceItem))
        assertEquals("speed · other · calories", listOf(7, 99, 9).joinToString(" · ", transform = ::faceItem))
        // As chosen on the owner's watch on 2026-12-24.
        assertEquals("average pace · average speed · time", listOf(6, 8, 0x12).joinToString(" · ", transform = ::faceItem))
        assertEquals("date · other · other", listOf(0x13, 10, 11).joinToString(" · ", transform = ::faceItem))
        assertEquals(12, FACE_ITEMS.size)
    }

    @Test fun oneLineForAllAlerts() {
        assertEquals("off", alertsText(listOf("calories" to 0, "time 1" to 0, "time 2" to 0)))
        assertEquals("time 1", alertsText(listOf("calories" to 0, "time 1" to ALERT_ONCE, "time 2" to 0)))
        assertEquals("calories, time 2", alertsText(listOf("calories" to ALERT_REPEAT, "time 1" to 0, "time 2" to ALERT_ONCE)))
        assertEquals("–", alertsText(listOf("calories" to 0, "time 1" to null, "time 2" to 0)))
    }

    @Test fun workoutAlerts() {
        assertEquals(listOf("off", "once", "repeating"), ALERT_STATES.map { it.second })
    }

    @Test fun hoursAndMinutes() = assertEquals(
        listOf("5 min", "1 h", "1 h 30 min", "2 h 15 min", "10 h", "100 h", "0 min"),
        listOf(5, 60, 90, 135, 600, 6000, 0).map(::timeText),
    )

    @Test fun monthlyGoals() {
        assertEquals("100 km · 10 h", monthText(1000, 600, miles = false))
        assertEquals("62.5 mi · 1 h 30 min", monthText(625, 90, miles = true))
        assertEquals(null, monthText(1000, null, miles = false))
        assertEquals(null, monthText(null, 600, miles = false))
    }

    @Test fun draftIsNeverPrinted() = assertEquals("ProfileDraft(hidden)", profileDraft(someone).toString())

    @Test
    fun `all three alerts on is short enough for the row`() {
        assertEquals("all", alertsText(listOf("calories" to 2, "time 1" to 1, "time 2" to 1)))
    }

    @Test fun unitMessages() {
        val sending = Message("sending…", Sign.Going)
        val saved = Message("saved on the watch", Sign.Done)
        val refused = Message("the watch did not keep that", Sign.Failed)
        fun message(
            sending: Boolean = false, waiting: Boolean = false, outcome: Message? = null, stored: Message? = null,
            connected: Boolean = true, given: Boolean = true, asked: Boolean = true,
        ) = unitMessage(sending, waiting, outcome, stored, connected, given, asked, GBX_100)
        assertEquals(null, message())
        assertEquals(sending, message(sending = true, outcome = refused)) // the one before
        assertEquals(sending, message(waiting = true, outcome = saved, stored = sending))
        assertEquals(saved, message(outcome = saved, stored = refused)) // of another row, earlier
        assertEquals(refused, message(outcome = refused, connected = false))
        assertEquals(saved, message(stored = saved, given = false))
        assertEquals(Message(notConnectedHint(GBX_100)), message(connected = false))
        assertEquals(Message("fill in the profile first"), message(given = false))
        assertEquals(Message("reading…", Sign.Going), message(given = false, asked = false))
    }

    @Test fun outcomeOfChangingAUnit() {
        assertEquals(Message("saved on the watch", Sign.Done), unitOutcome(kept = true, busy = false))
        assertEquals(Message("saved on the watch", Sign.Done), unitOutcome(kept = true, busy = true))
        assertEquals(Message("no answer from the watch", Sign.Failed), unitOutcome(kept = null, busy = false))
        assertEquals(Message("the watch did not keep that", Sign.Failed), unitOutcome(kept = false, busy = false))
        assertEquals(LEAVE_FIRST, unitOutcome(kept = false, busy = true))
        assertEquals(Sign.Failed, LEAVE_FIRST.sign)
    }

    @Test fun profileMessages() {
        val sending = Message("sending…", Sign.Going)
        fun message(leaving: Boolean = false, valid: Boolean = true, given: Boolean = true, changed: Boolean = false, stored: Message? = sending) =
            profileMessage(leaving, valid, given, changed, stored)
        assertEquals(sending, message())
        assertEquals(null, message(stored = null))
        assertEquals(null, message(changed = true)) // about what was there before
        assertEquals(Message("check the numbers"), message(valid = false, changed = true))
        assertEquals(Message("no profile yet. fill in everything"), message(valid = false, given = false))
        assertEquals(Message("not saved · back again to drop the changes"), message(leaving = true, valid = false, changed = true))
    }

    @Test fun lapsInMiles() = assertEquals(listOf("0.5 mi", "1 mi"), listOf(5, 10).map { lapText(it, miles = true) })

    @Test fun hoursWithHalvesOfTheDay() =
        assertEquals(listOf("12:00 am", "9:00 am", "12:00 pm", "10:00 pm", "not set"), listOf(0, 9, 12, 22, 255).map { hourText(it, h24 = false) })

    @Test fun waitsForAWatchThatConnectsByItsButton() = assertEquals(
        Message("to send it, hold C (bottom left button) for 3 seconds"),
        settingMessage(waiting = true, connected = false, notKept = false, known = true, busy = false, WatchModel.MTG_B4000),
    )

    @Test fun pageMessages() {
        val sending = Message("sending…", Sign.Going)
        val synced = Message("synced", Sign.Done)
        val saved = Message("saved on the watch", Sign.Done)
        fun message(waiting: Boolean = false, outcome: Message? = null, stored: Message? = null, connected: Boolean = true) =
            pageMessage(waiting, outcome, stored, connected, GBX_100)
        assertEquals(null, message())
        assertEquals(sending, message(waiting = true, outcome = synced, stored = sending))
        assertEquals(synced, message(outcome = synced, stored = saved))
        assertEquals(saved, message(stored = saved, connected = false))
        assertEquals(Message(notConnectedHint(GBX_100)), message(connected = false))
    }
}
