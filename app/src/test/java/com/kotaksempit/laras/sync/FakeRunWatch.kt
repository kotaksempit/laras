package com.kotaksempit.laras.sync

import com.kotaksempit.laras.hex
import com.kotaksempit.laras.protocol.recorded
import com.kotaksempit.laras.toHex
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import java.io.IOException
import kotlin.experimental.inv

private const val LIST = 0x46A000

/**
 * A watch that serves stored runs in the order recorded from the owner's watch on 2026-12-23. [sent] lists
 * requests as "R ..." and data-channel messages as "D ...".
 */
class FakeRunWatch(slots: Int = 2) : BulkIo {
    val memory = mutableMapOf<Int, ByteArray>()
    val sent = mutableListOf<String>()
    private val packets = Channel<BulkPacket>(Channel.UNLIMITED)

    /** Answers "busy" this many times. */
    var busy = 0

    /** Damages the next so many copies of the part at this address. */
    val damaged = mutableMapOf<Int, Int>()

    /** Drops the link when the part at this address is asked for. */
    var dropAt: Int? = null

    /** Keeps sending when the part at this address is asked for, and never says that it is done. */
    var endlessAt: Int? = null

    /** The category being sent without end. Only an abort of it stops that; everything else goes unanswered. */
    private var endless: Int? = null

    /** Called for every part asked for. */
    var onRead: suspend (Int) -> Unit = {}

    init {
        val list = ByteArray(256) { -1 }
        repeat(slots) { slot ->
            list[slot / 8] = (list[slot / 8].toInt() and (1 shl (slot % 8)).inv()).toByte()
            val run = if (slot % 2 == 0) "run1" else "run2"
            memory[LIST + 0x100 * (slot + 1)] = recorded("$run-header")
        }
        memory[LIST] = list
        for ((at, name) in listOf(0x47A000 to "run1-log", 0x47B000 to "run1-laps", 0x47C000 to "run2-log", 0x47D000 to "run2-laps")) {
            memory[at] = recorded(name)
        }
    }

    fun change(address: Int, at: Int, bytes: String) = hex(bytes).copyInto(memory.getValue(address), at)

    /** Addresses asked for, without the list. */
    val reads get() = sent.filter { it.startsWith("R 00") && !it.startsWith("R 00 1C") }.map { address(hex(it.drop(2))) } - LIST

    private fun address(b: ByteArray) = (0..3).fold(0) { a, k -> a or ((b[2 + k].toInt() and 0xFF) shl (8 * k)) }
    private fun reply(s: String) = packets.trySend(BulkPacket(true, hex(s)))
    private fun data(s: String) = packets.trySend(BulkPacket(false, hex(s)))

    override suspend fun request(value: ByteArray) {
        sent += "R ${value.toHex()}"
        val category = value[1].toInt()
        if (endless != null) {
            if (value[0].toInt() == 3 && category == endless) endless = null
            return
        }
        when {
            value[0].toInt() == 0 && category == 0x1C -> {
                lateMs = openDelayMs
                reply(value.toHex())
            }
            value[0].toInt() == 0 -> serve(category, address(value), whole = value.size == 10)
        }
    }

    private suspend fun serve(category: Int, address: Int, whole: Boolean) {
        onRead(address)
        if (address == dropAt) throw IOException("dropped")
        reply("00 %02X 00 00 00 00 00 00 00 00".format(category))
        val plain = memory[address] ?: throw AssertionError("read of %X".format(address))
        val part = if (plain.size == 256) 256 else 512
        val raw = plain.asList().chunked(part).flatMap { p ->
            val b = p.map { it.inv() }.toByteArray()
            val c = crc16(b, 0, b.size)
            b.asList() + c.toByte() + (c shr 8).toByte()
        }.toByteArray()
        damaged[address]?.takeIf { it > 0 }?.let { damaged[address] = it - 1; raw[100] = raw[100].inv() }
        // The length is 4 bytes. Seen on the owner's watch on 2026-12-23: it takes a missing one from what it had in
        // memory, which was 00 for a first block and EC for a second.
        if (address == endlessAt || (!whole && address == 0x47E000)) {
            endless = category
            return
        }
        raw.asList().chunked(200).forEach { packets.trySend(BulkPacket(false, byteArrayOf(5) + it)) }
        reply("%02X %02X 00 00 00 00 00".format(if (part == 256) 9 else 7, category))
    }

    /** How long the watch takes to answer that it will hand over runs. The owner's: 8 to 10 s. */
    var openDelayMs = 0L

    /** How long the watch takes to answer the first message about the connection's speed. */
    var speedDelayMs = 0L
    private var lateMs = 0L

    /** Called for every data message. */
    var onSend: () -> Unit = {}

    override suspend fun send(value: ByteArray) {
        onSend()
        sent += "D ${value.toHex()}"
        if (endless != null) return
        when (value[0].toInt()) {
            0 -> if (busy-- > 0) data("00 01 04") else data("00 00 00")
            4 -> { lateMs = speedDelayMs; speedDelayMs = 0; data("04 00 38 01 38 01 04 00 58 02") }
            6 -> data("06 BA 01 00 10 00 00 00 02")
        }
    }

    override suspend fun next(): BulkPacket {
        delay(lateMs).also { lateMs = 0 }
        packets.tryReceive().getOrNull()?.let { return it }
        if (endless == null) return packets.receive()
        delay(150)
        return BulkPacket(false, ByteArray(515) { 5 })
    }
}
