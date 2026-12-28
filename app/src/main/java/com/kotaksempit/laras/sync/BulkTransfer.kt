package com.kotaksempit.laras.sync

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException

private const val SILENCE_TIMEOUT_MS = 30_000L

/** For data that comes at once; the owner may be waiting to change something. */
private const val SHORT_SILENCE_TIMEOUT_MS = 5_000L

/** A long history over the watch's slow link takes a while, but edits wait for it. */
private const val COLLECT_TIMEOUT_MS = 180_000L
private const val START = 0x00
private const val ABORT = 0x03
private const val END = 0x04

const val CATEGORY_STEPS = 0x11
const val CATEGORY_STATUS = 0x05

/** A notification during a bulk transfer: a reply on `0023`, otherwise data on `0024`. */
class BulkPacket(val isReply: Boolean, val bytes: ByteArray)

/** The watch's bulk-transfer characteristics, with notifications on. */
interface BulkIo {
    suspend fun request(value: ByteArray)

    /** Writes to the data characteristic, which the watch does not acknowledge. */
    suspend fun send(value: ByteArray)

    /** The next notification; waits for one, and throws if the connection drops. */
    suspend fun next(): BulkPacket
}

/**
 * Collects one category's data, passes it to [save], and only if that returns true tells the watch it arrived.
 * Otherwise, or if anything before that fails, the transfer is aborted so the watch keeps its data.
 * Returns the size. With a [fixed] size the watch announces nothing, and we name it instead.
 */
suspend fun BulkIo.transfer(category: Int, fixed: Int? = null, save: suspend (ByteArray) -> Boolean): Int {
    val length = fixed ?: 0
    fun command(c: Int) = byteArrayOf(c.toByte(), category.toByte(), length.toByte(), (length shr 8).toByte(), (length shr 16).toByte())
    val size: Int
    val confirm = try {
        request(command(START))
        val all = withTimeoutOrNull(COLLECT_TIMEOUT_MS) { collect(category, fixed) } ?: throw IOException("data took too long")
        size = all.size
        save(all)
    } catch (e: Throwable) {
        withContext(NonCancellable) { runCatching { request(command(ABORT)) } }
        throw e
    }
    request(command(if (confirm) END else ABORT))
    return size
}

/** Waits for the announced or [fixed] number of bytes. The reply and the data may come in either order. */
private suspend fun BulkIo.collect(category: Int, fixed: Int?): ByteArray {
    val data = ByteArrayOutputStream()
    var expected = fixed
    val patience = if (fixed == null) SILENCE_TIMEOUT_MS else SHORT_SILENCE_TIMEOUT_MS
    while (expected == null || data.size() < expected) {
        val packet = withTimeoutOrNull(patience) { next() }
            ?: throw IOException("no more data after ${data.size()} bytes")
        val b = packet.bytes
        if (!packet.isReply) {
            // Without replies, this is how the watch breaks it off.
            if (fixed != null && b.size == 2 && b[0].toInt() == ABORT && b[1].toInt() == 0) throw IOException("transfer refused")
            data.write(b)
        } else if (b.size >= 2 && b[1].toInt() and 0xFF == category) {
            if (b[0].toInt() != START || b.size < 4) throw IOException("transfer refused")
            expected = (b[2].toInt() and 0xFF) or ((b[3].toInt() and 0xFF) shl 8)
        }
    }
    if (data.size() > expected) throw IOException("more data than announced")
    return data.toByteArray()
}
