package com.kotaksempit.laras.sync

import com.kotaksempit.laras.hex
import com.kotaksempit.laras.protocol.UNASKED
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.experimental.inv

/**
 * A link over a shared [FakeWatchIo]. [connectGate] holds up connecting, [setupGate] the setup after the
 * radio link is up, [writeGate] every write.
 */
class FakeWatchLink(
    private val io: FakeWatchIo,
    private val connectGate: CompletableDeferred<Unit>? = null,
    private val writeGate: CompletableDeferred<Unit>? = null,
    private val setupGate: CompletableDeferred<Unit>? = null,
    private val steps: BulkIo = FakeBulk(),
) : WatchLink {
    override val isConnected = MutableStateFlow(false)
    override var endedByWatch = false

    /** Ending a bulk transfer takes this long, unless the link is closed. */
    var tidyMs = 0L
    private val said = Channel<ByteArray>(Channel.UNLIMITED)
    override val events: Flow<ByteArray> = said.receiveAsFlow()

    /** The watch sends [bytes] by itself. */
    fun say(bytes: String) {
        val value = hex(bytes)
        if (value[0].toInt() and 0xFF in UNASKED) said.trySend(value) // as the real link does
    }

    var autoConnect: Boolean? = null
    var closed = false
    val bulkReplies = mutableListOf<Boolean>()
    var bondRequests = 0

    override suspend fun connect(autoConnect: Boolean) {
        this.autoConnect = autoConnect
        connectGate?.await()
        isConnected.value = true
        setupGate?.await()
    }

    override suspend fun ensureBonded(): Boolean {
        bondRequests++
        return false
    }

    override suspend fun read(cls: Int, vararg args: Int): ByteArray {
        if (!isConnected.value) throw IOException("not connected")
        return io.read(cls, *args)
    }

    override suspend fun write(value: ByteArray) {
        if (!isConnected.value) throw IOException("not connected")
        writeGate?.await()
        io.write(value)
    }

    override suspend fun ask(value: ByteArray, withinMs: Long): ByteArray {
        if (!isConnected.value) throw IOException("not connected")
        return io.ask(value, withinMs)
    }

    override suspend fun <T> bulk(replies: Boolean, block: suspend BulkIo.() -> T): T {
        bulkReplies += replies
        if (!isConnected.value) throw IOException("not connected")
        try {
            return steps.block()
        } finally {
            withContext(NonCancellable) { withTimeoutOrNull(tidyMs) { isConnected.first { !it } } }
        }
    }

    /** What was sent for the watch to show, readable: `+7 ! title` or `-7`. */
    val messages = mutableListOf<String>()

    /** The connection is lost with this many messages from now, before it can be told whether they arrived. */
    var dropAtMessage = 0

    override suspend fun message(piece: ByteArray) {
        if (!isConnected.value) throw IOException("not connected")
        val b = piece.map { it.inv() }.toByteArray()
        fun int16(at: Int) = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)
        val id = int16(0) or (int16(2) shl 16)
        val title = 24 + int16(22)
        messages += if (b[4].toInt() == 2) "-$id" else "+$id ${if (b[5].toInt() == 1) "! " else ""}${String(b, title + 2, int16(title))}"
        if (dropAtMessage > 0 && --dropAtMessage == 0) {
            drop()
            throw IOException("lost")
        }
    }

    fun drop(byWatch: Boolean = false) {
        endedByWatch = byWatch
        isConnected.value = false
    }

    override fun close() {
        closed = true
        isConnected.value = false
    }
}
