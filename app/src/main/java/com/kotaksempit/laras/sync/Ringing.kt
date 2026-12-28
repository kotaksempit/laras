package com.kotaksempit.laras.sync

/** The notification of a call. [incoming] is what it says itself; null if it does not. [fullScreen] ones may take the whole screen. */
class CallNote(val key: String, val incoming: Boolean?, val fullScreen: Boolean = false)

/** What the phone's audio is busy with. */
enum class PhoneAudio { Quiet, Rings, Talks }

/** A call the owner makes has a notification a moment before the phone's audio is ready for talking. */
private const val OWN_CALL_MS = 1_000L

/**
 * Tells which calls are ringing. Samsung's phone app calls one "ongoing" while it still rings, but asks for the whole
 * screen after about two seconds, as for a new call. The phone's audio tells at once, though not always while the phone
 * is on vibrate. It does say when somebody is talking.
 */
class Ringing {
    private val seenAt = mutableMapOf<String, Long>()
    private val answered = mutableSetOf<String>()

    /** Look again after this long, if set. */
    var lookAgainMs: Long? = null
        private set

    /** Somebody talked since the last look, perhaps for a moment only. */
    @Volatile private var talked = false

    /** The audio has just changed. */
    fun heard(audio: PhoneAudio) {
        if (audio == PhoneAudio.Talks) talked = true
    }

    /** Keys of those in [calls] that ring. */
    fun of(calls: List<CallNote>, audio: PhoneAudio, nowMs: Long): Set<String> {
        val keys = calls.map { it.key }.toSet()
        seenAt.keys.retainAll(keys)
        answered.retainAll(keys)
        lookAgainMs = null
        if (talked) answered += keys
        talked = false
        return calls.filter { rings(it, audio, nowMs) }.map { it.key }.toSet()
    }

    private fun rings(call: CallNote, audio: PhoneAudio, nowMs: Long): Boolean {
        if (call.incoming == true) return true
        val left = OWN_CALL_MS - (nowMs - seenAt.getOrPut(call.key) { nowMs })
        if (audio == PhoneAudio.Talks) answered += call.key
        if (call.key in answered) return false
        if (audio == PhoneAudio.Rings) return true
        if (call.incoming == false && !call.fullScreen) return false
        if (call.incoming == null && call.fullScreen || left <= 0) return true
        lookAgainMs = left
        return false
    }
}
