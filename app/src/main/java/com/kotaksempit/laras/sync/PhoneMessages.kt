package com.kotaksempit.laras.sync

import com.kotaksempit.laras.protocol.Message
import com.kotaksempit.laras.protocol.MessageKind
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.serialization.Serializable

/** What the owner lets through to the watches. */
@Serializable
data class MessageRules(
    val calls: Boolean = true,
    /** All apps but [except], or else only those. */
    val apps: Boolean = true,
    val except: Set<String> = emptySet(),
) {
    fun allows(app: String): Boolean = apps != (app in except)

    /** With [app] let through or not. */
    fun with(app: String, on: Boolean): MessageRules = copy(except = if (on == apps) except - app else except + app)
}

/** A notification as Android has it. Never to be logged or stored. */
class Posted(
    val key: String,
    val app: String,
    val appName: String?,
    val title: String?,
    val text: String?,
    val postedMs: Long,
    /** What the app says; 0 if nothing. */
    val whenMs: Long = 0,
    val category: String? = null,
    /** Ongoing, or of a service: it stays until something is over. */
    val stays: Boolean = false,
    /** Those of one app that belong together, and whether this one only sums up the others. */
    val group: String? = null,
    val groupSummary: Boolean = false,
    /** The phone itself shows it without a sound. */
    val silent: Boolean = false,
    /** Do not disturb is on, and this is no exception. */
    val muted: Boolean = false,
    val alertOnce: Boolean = false,
    /** For a call: somebody is calling, and nobody has answered yet. */
    val ringing: Boolean = false,
) {
    override fun toString() = "Posted(hidden)"
}

private const val CALL = "call"
private const val MISSED_CALL = "missed_call"

/** These tell how something is going, not that something happened. */
private val GOING_ON = setOf("transport", "progress", "service", "sys", "navigation", "stopwatch", "location_sharing", "workout")

/** When each app last sent something that could go to a watch, whether allowed or not. */
fun sendersIn(posted: List<Posted>): Map<String, Long> =
    posted.filter { it.category != CALL && it.tellsSomething }.groupBy { it.app }.mapValues { (_, all) -> all.maxOf { it.postedMs } }

/** Something happened, and the phone does not keep quiet about it. */
private val Posted.tellsSomething get() = !stays && !silent && category !in GOING_ON

/** Those of [posted] that go to the watches. */
fun messagesFor(posted: List<Posted>, rules: MessageRules, zone: ZoneId): List<PhoneMessage> = posted.mapNotNull { p ->
    val sumsUp = p.groupSummary && posted.any { it !== p && it.app == p.app && it.group == p.group && !it.groupSummary }
    val call = p.category == CALL
    val wanted = when {
        sumsUp -> false
        call -> p.ringing && rules.calls
        else -> p.tellsSomething && rules.allows(p.app)
    }
    val text = p.text?.trim().orEmpty()
    val title = p.title?.trim().orEmpty().takeUnless { it == p.appName }.orEmpty() // the watch's list shows titles only
        .ifEmpty { if (call && text.isEmpty()) "incoming call" else "" }
    if (!wanted || text.isEmpty() && title.isEmpty()) return@mapNotNull null
    val at = if (p.whenMs in 1..p.postedMs) p.whenMs else p.postedMs
    PhoneMessage(
        key = fingerprint(p.key),
        // The phone app changes the rest while it rings.
        mark = if (call) fingerprint(title) else fingerprint(title, text, if (p.alertOnce) "" else p.whenMs.toString()),
        atMs = p.postedMs,
        quiet = p.alertOnce,
        Message(
            kind(p.category), LocalDateTime.ofInstant(Instant.ofEpochMilli(at), zone),
            p.appName.takeUnless { call }, title.ifEmpty { text }, text,
        ),
        p.muted,
    )
}

private fun kind(category: String?): MessageKind = when (category) {
    CALL -> MessageKind.Call
    MISSED_CALL -> MessageKind.MissedCall
    "msg", "email" -> MessageKind.Mail
    "event", "alarm", "reminder" -> MessageKind.Schedule
    "promo" -> MessageKind.News
    else -> MessageKind.Other
}

/** To tell messages apart without keeping what they say. */
private fun fingerprint(vararg parts: String): String =
    MessageDigest.getInstance("SHA-256").digest(parts.joinToString("\u0000").toByteArray()).copyOf(12).toHexString()
