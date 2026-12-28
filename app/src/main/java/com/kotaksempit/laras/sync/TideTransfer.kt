package com.kotaksempit.laras.sync

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

private const val CATEGORY_TIDE = 0x23
private const val ANSWER_TIMEOUT_MS = 15_000L
private const val PIECE_GAP_MS = 400L // as Casio's app leaves
private const val MOST_AT_ONCE = 512

private const val START = 0
private const val SIZE = 2
private const val ABORT = 3
private const val END = 4
private const val DATA = 5

private const val BUSY = 4
private const val PREPARING = 7

/** The watch does not take a port now. */
class TideRefused(val reason: Int) : IOException("refused, reason $reason") {
    val worthAnotherTry: Boolean get() = reason == BUSY || reason == PREPARING
}

/**
 * Hands a port's [record] to the watch. Returns only once the watch confirmed it; it does not show the port
 * before it is chosen in the tide setting. [onAccepted] is called when it starts to take it. Broken off properly
 * if anything fails.
 */
suspend fun BulkIo.sendTide(record: ByteArray, onAccepted: () -> Unit = {}) {
    fun command(c: Int, length: Int = 0) =
        byteArrayOf(c.toByte(), CATEGORY_TIDE.toByte(), length.toByte(), (length shr 8).toByte(), (length shr 16).toByte())

    var confirmed = false
    var refused = false
    try {
        request(command(START, record.size))
        val start = tideAnswer(START, reply = false)
        if (start.getOrNull(1)?.toInt() != 0) {
            refused = true
            throw TideRefused(start.getOrNull(2)?.toInt() ?: -1)
        }
        onAccepted()
        val size = tideAnswer(SIZE, reply = false)
        val room = if (size.size < 3) 0 else ((size[1].toInt() and 0xFF) or ((size[2].toInt() and 0xFF) shl 8)) - 4
        if (room !in 1..MOST_AT_ONCE) throw IOException("unusable size")
        for (from in record.indices step room) {
            send(byteArrayOf(DATA.toByte()) + record.copyOfRange(from, minOf(from + room, record.size)))
            delay(PIECE_GAP_MS)
        }
        tideAnswer(END, reply = true)
        confirmed = true
    } finally {
        if (!confirmed) {
            withContext(NonCancellable) { runCatching { if (refused) send(byteArrayOf(ABORT.toByte(), 0)) else request(command(ABORT)) } }
        }
    }
    request(command(END))
}

/** The next message of this [kind] on the reply or the data side. */
private suspend fun BulkIo.tideAnswer(kind: Int, reply: Boolean): ByteArray {
    while (true) {
        val p = withTimeoutOrNull(ANSWER_TIMEOUT_MS) { next() } ?: throw IOException("no answer")
        if (p.bytes.isEmpty()) continue
        if (p.isReply && p.bytes[0].toInt() == ABORT) throw IOException("stopped by the watch")
        if (p.isReply == reply && p.bytes[0].toInt() == kind) return p.bytes
    }
}
