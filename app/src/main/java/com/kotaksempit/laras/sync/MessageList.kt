package com.kotaksempit.laras.sync

import com.kotaksempit.laras.protocol.Message
import kotlinx.serialization.Serializable

/** The watch keeps this many, and drops the oldest for a new one. */
const val LIST_SIZE = 10

/**
 * One notification the phone shows now. [key] stays the same while it is changed, [mark] tells what it says; both are
 * only fingerprints, so that they may be stored. A [quiet] change is not worth interrupting for. A [muted] one waits, as the
 * phone is not to disturb now.
 */
class PhoneMessage(val key: String, val mark: String, val atMs: Long, val quiet: Boolean, val message: Message, val muted: Boolean = false)

enum class Place {
    /** It may have arrived. */
    Sending,
    There,

    /** The owner wants it gone from the watch. */
    Leaving,

    /** The phone still shows it, but the watch no longer does and should not again. */
    Gone,
}

/** What we know about one message on the watch. Holds nothing of what it says. */
@Serializable
data class OnWatch(val key: String, val mark: String, val id: Int, val place: Place)

/**
 * What to do so that the watch shows what the phone does: first [remove], then [show], oldest first; [popUp] is the one
 * of those to interrupt for. [known] is what to remember before that.
 */
class MessagePlan(val remove: List<OnWatch>, val show: List<PhoneMessage>, val popUp: PhoneMessage?, val known: List<OnWatch>)

/** [phone] is all it shows now that the watch may have. */
fun plan(held: List<OnWatch>, phone: List<PhoneMessage>): MessagePlan {
    val now = phone.associateBy { it.key }
    val before = held.associateBy { it.key }
    val remove = held.filter { it.place == Place.Sending || it.place == Place.Leaving || it.place == Place.There && now[it.key]?.mark != it.mark }
    val due = phone.sortedBy { it.atMs }.filter { m -> !m.muted && before[m.key].let { it == null || it.mark != m.mark || it.place == Place.Sending } }
    val newest = phone.sortedBy { it.atMs }.takeLast(LIST_SIZE).toSet()
    val (show, tooOld) = due.partition { it in newest }
    val popUp = show.lastOrNull()?.takeUnless { it.quiet && it.key in before }
    val known = held.filterNot { it.place == Place.Gone && it.key !in now } +
        tooOld.filter { it.key !in before }.map { OnWatch(it.key, it.mark, id = 0, Place.Gone) }
    return MessagePlan(remove, show, popUp, known)
}

/**
 * After [gone] was taken off the watch. While the phone still shows it, or we cannot tell ([phone] is null), we remember
 * that the watch had it.
 */
fun removed(held: List<OnWatch>, gone: OnWatch, phone: List<PhoneMessage>?): List<OnWatch> = held.mapNotNull {
    when {
        it.id != gone.id || it.key != gone.key -> it
        it.place == Place.Sending || phone != null && phone.none { p -> p.key == it.key } -> null // perhaps it never arrived
        else -> it.copy(place = Place.Gone)
    }
}

/** With [m] as message [id] in place of what there was of it. */
fun sending(held: List<OnWatch>, m: PhoneMessage, id: Int): List<OnWatch> = held.filter { it.key != m.key } + OnWatch(m.key, m.mark, id, Place.Sending)

/** Message [id] has arrived. */
fun arrived(held: List<OnWatch>, id: Int): List<OnWatch> = held.map { if (it.id == id && it.place == Place.Sending) it.copy(place = Place.There) else it }

/** For the owner's "clear the watch". */
fun cleared(held: List<OnWatch>): List<OnWatch> = held.map { if (it.place == Place.Gone) it else it.copy(place = Place.Leaving) }

/** How many the watch shows, as far as we know. */
fun countOn(held: List<OnWatch>): Int = held.count { it.place == Place.There || it.place == Place.Sending }.coerceAtMost(LIST_SIZE)
