package com.kotaksempit.laras.sync

import com.kotaksempit.laras.hex
import com.kotaksempit.laras.toHex
import kotlinx.coroutines.awaitCancellation
import java.io.IOException
import kotlin.experimental.inv

/** What the watch announces for the recorded transfer, and its record with the wearer's profile zeroed. */
val STEPS_REPLY = BulkPacket(true, hex("00 11 12 00 00 00 00"))
val STEPS_RECORD: ByteArray =
    hex("10 00 1A 0C 16 0B 29 94 01 00 00 0D 00 00 00 00 00 00").map { it.inv() }.toByteArray()

/** Plays back [packets], then stays silent. [events] lists requests and whatever a test adds. */
class FakeBulk(vararg packets: BulkPacket) : BulkIo {
    private val queue = ArrayDeque(packets.toList())
    val events = mutableListOf<String>()

    /** A request that fails, as readable bytes. */
    var failing: String? = null

    /** Runs before each packet is handed over. */
    var beforePacket: suspend () -> Unit = {}

    override suspend fun request(value: ByteArray) {
        events += value.toHex()
        if (value.toHex() == failing) throw IOException("request failed")
    }

    override suspend fun send(value: ByteArray) {
        events += "data ${value.toHex()}"
    }

    override suspend fun next(): BulkPacket {
        beforePacket()
        return queue.removeFirstOrNull() ?: awaitCancellation()
    }
}
