package com.kotaksempit.laras.sync

import com.kotaksempit.laras.hex
import com.kotaksempit.laras.toHex
import kotlinx.coroutines.channels.Channel
import java.io.ByteArrayOutputStream

/** A watch that takes a tide port, as recorded from the owner's. [sent] lists requests as "R ..." and data as "D ...". */
class FakeTideWatch : BulkIo {
    val sent = mutableListOf<String>()
    val records = mutableListOf<ByteArray>()
    private val packets = Channel<BulkPacket>(Channel.UNLIMITED)
    private var data = ByteArrayOutputStream()

    /** Refuses this many times, for [reason]. */
    var refusals = 0
    var reason = 4
    var size = "02 BA 01"

    /** Says nothing to messages that start with this. */
    var deafTo: String? = null

    /** Sent instead of the confirmation. */
    var ending = "04 23 00 00 00 00 00"
    var onRequest: suspend (String) -> Unit = {}

    override suspend fun request(value: ByteArray) {
        val s = value.toHex()
        sent += "R $s"
        onRequest(s)
        if (deafTo?.let(s::startsWith) == true || !s.startsWith("00 23")) return
        data = ByteArrayOutputStream()
        if (refusals > 0) {
            refusals--
            packets.trySend(BulkPacket(false, hex("00 01 %02X".format(reason))))
        } else {
            packets.trySend(BulkPacket(false, hex("00 00 00")))
            packets.trySend(BulkPacket(false, hex(size)))
        }
    }

    override suspend fun send(value: ByteArray) {
        sent += "D ${value.toHex()}"
        if (value[0].toInt() != 5 || deafTo == "05") return
        data.write(value, 1, value.size - 1)
        if (data.size() < 1009) return
        records += data.toByteArray()
        packets.trySend(BulkPacket(true, hex(ending)))
    }

    override suspend fun next(): BulkPacket = packets.receive()
}
