package com.kotaksempit.laras.ui

import com.kotaksempit.laras.protocol.cleanTimerName
import com.kotaksempit.laras.protocol.TIMER_NAME
import com.kotaksempit.laras.data.OnWatch
import com.kotaksempit.laras.data.Preset
import com.kotaksempit.laras.protocol.TimerSet
import com.kotaksempit.laras.protocol.WatchTimer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimerFormatTest {
    private val set = TimerSet(listOf(WatchTimer("RUN", 180), WatchTimer("WALK", 120)), 5)
    private val preset = Preset("a", "intervals", set)

    @Test fun parsesTimes() {
        assertEquals(15, parseTime("", "15"))
        assertEquals(1500, parseTime("25", ""))
        assertEquals(61, parseTime("01", "01"))
        assertEquals(3600, parseTime("60", "00"))
    }

    @Test fun pastedTimes() {
        assertEquals("3" to "00", pastedTime("3:00"))
        assertEquals("12" to "30", pastedTime(" 12.30 "))
        assertEquals("1" to "5", pastedTime("1 min 5 s"))
        listOf("", "3", "300", "3:", ":30", "1:02:03", "123:00", "3:000").forEach { assertNull(it, pastedTime(it)) }
    }

    @Test fun digitsOfWhatIsTyped() {
        assertEquals("3", twoDigits("3"))
        assertEquals("12", twoDigits("123"))
        assertEquals("3", twoDigits("3:"))
        assertEquals("5", twoDigits("-5"))
        assertEquals("1", twoDigits("1:02:03"))
        assertEquals("", twoDigits("a"))
    }

    @Test fun timesTheWatchCannotHold() {
        listOf("" to "", "0" to "0", "60" to "1", "61" to "0", "1" to "60", "a" to "5", "-1" to "5", "99999999999" to "0")
            .forEach { (m, s) -> assertNull("$m:$s", parseTime(m, s)) }
    }

    @Test fun titles() {
        assertEquals("intervals", onWatchTitle(OnWatch.Is(preset)))
        assertEquals("intervals", onWatchTitle(OnWatch.Older(preset)))
        assertEquals("not read yet", onWatchTitle(OnWatch.Unknown))
        assertEquals("no timer", onWatchTitle(OnWatch.Empty))
        assertEquals("not one of your presets", onWatchTitle(OnWatch.Other(set)))
        assertEquals("no name", presetTitle(preset.copy(name = " ")))
    }

    @Test fun setLines() {
        assertEquals("RUN 3:00 · WALK 2:00 · 5 x", timersLine(set))
        assertEquals("RUN 3:00", timersLine(TimerSet(set.timers.take(1))))
    }

    @Test fun messages() {
        fun message(waiting: String? = null, connected: Boolean = true, sending: Boolean = false, arrived: String? = null) =
            timerMessage(waiting, connected, sending, arrived)
        assertNull(message())
        assertNull(message(connected = false)) // said beside "new preset"
        assertEquals(Message("sending intervals…", Sign.Going), message(waiting = "intervals", sending = true))
        assertEquals(Message("waiting for watch · intervals"), message(waiting = "intervals", connected = false))
        assertEquals(Message("sending intervals…", Sign.Going), message(waiting = "intervals", connected = false, sending = true)) // while connecting
        assertEquals(
            Message("the watch did not take intervals · reset the timer on the watch first, then send again", Sign.Failed), message(waiting = "intervals"),
        )
        assertEquals(Message("intervals is on the watch", Sign.Done), message(arrived = "intervals"))
        assertEquals(Message("sending other…", Sign.Going), message(waiting = "other", sending = true, arrived = "intervals"))
    }

    @Test fun namesAreShort() {
        assertEquals("intervals", shortName("intervals", PRESET_NAME))
        assertEquals("a".repeat(15), shortName("a".repeat(16), PRESET_NAME))
        assertEquals("no half of a sign", "a".repeat(14), shortName("a".repeat(14) + "\uD83C\uDFC3", PRESET_NAME))
    }

    /** What is typed is not cut any further on its way to the watch. */
    @Test fun timerNamesAreAsLongAsOnTheWatch() {
        val typed = shortName("abcdefghijklmnopqrst", TIMER_NAME)
        assertEquals("abcdefghijklmn", typed)
        assertEquals(typed.uppercase(), cleanTimerName(typed))
    }
}
