package com.kotaksempit.laras.protocol

import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.experimental.inv

/** What the watch draws beside a message. */
enum class MessageKind(val code: Int) { Other(0), Call(1), MissedCall(2), Schedule(5), Mail(6), News(7) }

/** A notification of the phone, as text for the watch. Never to be logged or stored. */
class Message(val kind: MessageKind, val at: LocalDateTime, val app: String?, val title: String?, val text: String?) {
    override fun toString() = "Message(hidden)"
}

/** How much text the watch takes, in bytes. */
data class TextLimits(val app: Int, val title: Int, val text: Int)

/** As the GBX-100 says; for an answer that is too short. */
private val LIMITS = TextLimits(app = 40, title = 40, text = 250)
private const val APP_LIMIT = 8
private const val TITLE_LIMIT = 10
private const val TEXT_LIMIT = 14

fun textLimits(payload: ByteArray): TextLimits =
    if (payload.size < TEXT_LIMIT + 2) LIMITS else TextLimits(payload.int16(APP_LIMIT), payload.int16(TITLE_LIMIT), payload.int16(TEXT_LIMIT))

/** From `3D`: whether the watch takes messages now. Null if [value] does not tell. */
fun takesMessages(value: ByteArray): Boolean? = when {
    value.size < 2 || value[0].toInt() != Cls.READINESS -> null
    value[1].toInt() in 0x00..0x02 -> true
    value[1].toInt() in 0x10..0x12 || value[1].toInt() == 0x20 -> false // busy, its settings are open, a run; or turned off
    else -> null
}

private const val LEAST_MTU = 23
private const val MOST_MTU = 517
private const val WRITE_HEADER = 4

/** How much goes in one write, from the watch's condition (`28`). */
fun pieceSize(condition: ByteArray): Int = (if (condition.size < 6) LEAST_MTU else condition.int16(4).coerceIn(LEAST_MTU, MOST_MTU)) - WRITE_HEADER

private fun ByteArray.int16(at: Int) = (this[at].toInt() and 0xFF) or ((this[at + 1].toInt() and 0xFF) shl 8)

private const val ADDED = 0
private const val REMOVED = 2
private const val DATE_LENGTH = 15
private val DATE = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss", Locale.ENGLISH)

/** With [popUp] the watch shows it at once, whatever it is doing. */
fun encodeMessage(id: Int, m: Message, popUp: Boolean, limits: TextLimits): ByteArray =
    encode(id, ADDED, popUp, m.kind.code, DATE.format(m.at).toByteArray(), listOf(m.app to limits.app, m.title to limits.title, null to 0, m.text to limits.text))

fun encodeRemoval(id: Int): ByteArray = encode(id, REMOVED, popUp = false, 0, ByteArray(DATE_LENGTH), List(4) { null to 0 })

private fun encode(id: Int, event: Int, popUp: Boolean, kind: Int, date: ByteArray, texts: List<Pair<String?, Int>>): ByteArray {
    val out = ByteArrayOutputStream()
    repeat(4) { out.write(id ushr (8 * it)) }
    out.write(event)
    out.write(if (popUp) 1 else 0)
    out.write(kind)
    out.write(date)
    texts.forEach { (text, most) ->
        val b = cut(text.orEmpty(), most)
        out.write(b.size)
        out.write(b.size shr 8)
        out.write(b)
    }
    return out.toByteArray()
}

/** Only tell how to write what is around them; the watch would draw a box. */
private val UNSEEN = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFE00-\\uFE0F\\uFEFF\\uFFFC]")

/** At most [most] bytes, without half a letter at the end. */
private fun cut(text: String, most: Int): ByteArray {
    val b = text.replace("\r\n", "\n").replace(UNSEEN, "").toByteArray()
    if (b.size <= most) return b
    var end = most
    while (end > 0 && b[end].toInt() and 0xC0 == 0x80) end-- // inside a letter
    return b.copyOf(end)
}

/** What is written, one after the other. */
fun pieces(message: ByteArray, size: Int): List<ByteArray> =
    message.map { it.inv() }.chunked(size) { it.toByteArray() }
