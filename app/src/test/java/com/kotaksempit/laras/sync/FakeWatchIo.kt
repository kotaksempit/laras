package com.kotaksempit.laras.sync

import com.kotaksempit.laras.toHex
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** Answers reads from per-class queues (a ByteArray payload or a Throwable) and records every write. */
class FakeWatchIo(val responses: Map<Int, List<Any>>, withArgs: Map<String, List<Any>> = emptyMap()) : WatchIo {
    private val queues = responses.mapValues { ArrayDeque(it.value) }.toMutableMap()
    private val argQueues = withArgs.mapValues { ArrayDeque(it.value) }.toMutableMap()
    val reads = mutableListOf<String>()
    val writes = mutableListOf<String>()

    override suspend fun read(cls: Int, vararg args: Int): ByteArray {
        val key = (listOf(cls) + args.toList()).joinToString(" ") { "%02X".format(it) }
        reads += key
        failingReads.remove(key)?.let { throw it }
        val q = argQueues[key] ?: queues[cls] ?: error("unexpected read $key")
        return when (val r = if (q.size > 1) q.removeFirst() else q.first()) {
            is ByteArray -> r
            is Throwable -> throw r
            else -> error("bad response")
        }
    }

    /** Classes whose writes are kept and returned by later reads, as a real watch would. */
    val stores = mutableSetOf<Int>()

    /** Reads that fail once each, as `2A`. */
    val failingReads = mutableMapOf<String, Throwable>()

    /** Called after every write. */
    var onWrite: suspend (String) -> Unit = {}

    private var failing: String? = null

    /** Makes the next write of exactly [bytes] fail. */
    fun failOnce(bytes: String) {
        failing = bytes
    }

    override suspend fun write(value: ByteArray) {
        if (value.toHex() == failing) {
            failing = null
            throw WatchError(0x81)
        }
        writes += value.toHex()
        val cls = value[0].toInt() and 0xFF
        val payload = ArrayDeque<Any>(listOf(value.copyOfRange(1, value.size)))
        if (cls in stores) if (cls == 0x44) argQueues[value.toHex().take(5)] = payload else queues[cls] = payload
        onWrite(value.toHex())
    }

    /** What the watch says about a write, by the beginning of that; a Throwable is thrown. Without one it stays silent. */
    var answers: Map<String, Any> = emptyMap()

    /** Called before an answer. */
    var beforeAnswer: suspend (String) -> Unit = {}

    override suspend fun ask(value: ByteArray, withinMs: Long): ByteArray {
        write(value)
        withTimeoutOrNull(withinMs) { beforeAnswer(value.toHex()) } ?: throw WatchTimeout()
        return when (val r = answers.entries.find { value.toHex().startsWith(it.key) }?.value) {
            is ByteArray -> r
            is Throwable -> throw r
            else -> {
                delay(withinMs)
                throw WatchTimeout()
            }
        }
    }

    val writeClasses: List<String> get() = writes.map { it.take(2) }
}
