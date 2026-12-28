package com.kotaksempit.laras.ble

import android.util.Log
import com.kotaksempit.laras.protocol.Cls
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** In-memory record of the last packets exchanged with the watch, for the debug screen and logcat (tag `laras`). */
object PacketLog {
    private const val MAX = 300
    private val format = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
    private val _entries = MutableStateFlow<List<String>>(emptyList())
    val entries: StateFlow<List<String>> = _entries

    fun add(outgoing: Boolean, bytes: ByteArray, tag: String) =
        note(packetText(outgoing, bytes), tag)

    /** A free-form line, e.g. connection state changes. [tag] names the watch. */
    fun note(text: String, tag: String = "app") {
        val line = "${LocalTime.now().format(format)} $tag $text"
        Log.d("laras", line)
        _entries.update { (it + line).takeLast(MAX) }
    }
}

/** What is about the wearer stays out. */
fun packetText(outgoing: Boolean, bytes: ByteArray): String {
    val hidden = bytes.size > 1 && bytes[0].toInt() == Cls.PROFILE
    val shown = if (hidden) "%02X (hidden)".format(bytes[0]) else bytes.joinToString(" ") { "%02X".format(it) }
    return (if (outgoing) "-> " else "<- ") + shown
}
