package com.kotaksempit.laras.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RingingTest {
    private val r = Ringing()
    private val samsung = listOf(CallNote("s", incoming = false, fullScreen = true))
    private fun rings(calls: List<CallNote>, talking: Boolean, at: Long) = rings(calls, if (talking) PhoneAudio.Talks else PhoneAudio.Quiet, at)
    private fun rings(calls: List<CallNote>, audio: PhoneAudio, at: Long) = r.of(calls, audio, at).isNotEmpty()

    /** Seen on the owner's phone: it says "ongoing" while it rings. On vibrate the audio stays as it was until the call is answered. */
    @Test fun samsungsPhoneAppSaysOngoing() {
        assertEquals("may be a call the owner makes", false, rings(samsung, false, 0))
        assertEquals(1_000L, r.lookAgainMs)
        assertEquals(true, rings(samsung, false, 1_000))
        assertNull(r.lookAgainMs)
        assertEquals("answered", false, rings(samsung, true, 5_000))
        assertEquals("hung up, and the notification is still there", false, rings(samsung, false, 9_000))
        assertNull(r.lookAgainMs)
        rings(emptyList(), false, 9_500)
        rings(samsung, false, 20_000)
        assertEquals("the next call has the same key", true, rings(samsung, false, 21_000))
    }

    private val early = listOf(CallNote("s", incoming = false)) // its first one, for about two seconds

    @Test fun ringsAtOnceIfTheAudioSaysSo() {
        assertEquals(true, rings(early, PhoneAudio.Rings, 0))
        assertEquals(true, rings(samsung, PhoneAudio.Rings, 2_200))
        assertEquals("answered", false, rings(samsung, PhoneAudio.Talks, 5_000))
        assertEquals("somebody else calls meanwhile", false, rings(samsung, PhoneAudio.Rings, 6_000))
    }

    @Test fun onVibrateTheTimeOfTheFirstOneCounts() {
        assertEquals(false, rings(early, PhoneAudio.Quiet, 0))
        assertEquals(true, rings(samsung, PhoneAudio.Quiet, 2_200))
    }

    @Test fun oneThatSaysNothing() {
        val some = listOf(CallNote("o", null))
        assertEquals(false, rings(some, false, 0))
        assertEquals(true, rings(some, false, 1_000))
    }

    @Test fun aCallTheOwnerMakes() {
        assertEquals(false, rings(samsung, false, 0))
        assertEquals(false, rings(samsung, true, 300))
        assertEquals(false, rings(samsung, true, 60_000))
        assertEquals(false, rings(samsung, false, 61_000))
    }

    /** Seen on the owner's phone, making a call: the audio said "talking" for 0.3 s only, between two looks. */
    @Test fun talkingForAMoment() {
        assertEquals(false, rings(samsung, false, 0))
        r.heard(PhoneAudio.Talks)
        r.heard(PhoneAudio.Quiet)
        assertEquals(false, rings(samsung, false, 300))
        assertEquals(false, rings(samsung, false, 2_200))
        rings(emptyList(), false, 7_000)
        rings(samsung, false, 20_000)
        assertEquals("the next one is new", true, rings(samsung, false, 21_000))
    }

    @Test fun talkingBeforeTheCallDoesNotCount() {
        r.heard(PhoneAudio.Talks)
        rings(emptyList(), false, 0)
        assertEquals(true, rings(samsung, PhoneAudio.Rings, 5_000))
    }

    @Test fun othersSaySo() {
        assertEquals(true, rings(listOf(CallNote("w", true)), false, 0))
        assertEquals("a second call", true, rings(listOf(CallNote("w", true)), true, 0))
        assertEquals(false, rings(listOf(CallNote("w", false)), false, 5_000))
        assertEquals(true, rings(listOf(CallNote("d", null, fullScreen = true)), false, 0))
        assertEquals("some keep that once answered", false, rings(listOf(CallNote("d", null, fullScreen = true)), true, 100))
    }
}
