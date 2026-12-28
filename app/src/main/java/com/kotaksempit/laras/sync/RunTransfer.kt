package com.kotaksempit.laras.sync

import com.kotaksempit.laras.protocol.BlockRef
import com.kotaksempit.laras.protocol.RUN_BLOCK_SIZE
import com.kotaksempit.laras.protocol.RUN_HEADER_SIZE
import com.kotaksempit.laras.protocol.RUN_SLOTS
import com.kotaksempit.laras.protocol.RunHeader
import com.kotaksempit.laras.protocol.RunLap
import com.kotaksempit.laras.protocol.RunSample
import com.kotaksempit.laras.protocol.parseLaps
import com.kotaksempit.laras.protocol.parseRunBlock
import com.kotaksempit.laras.protocol.parseRunHeader
import com.kotaksempit.laras.protocol.parseRunList
import com.kotaksempit.laras.protocol.parseSamples
import kotlin.experimental.inv
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Instant

private const val CATEGORY_SESSION = 0x1C
private const val CATEGORY_LIST = 0x1D
private const val CATEGORY_HEADER = 0x1E
private const val CATEGORY_LOG = 0x1F
private const val CATEGORY_LAPS = 0x20
private const val LIST_ADDRESS = 0x46A000

private const val START = 0
private const val ABORT = 3
private const val DONE = 4
private const val DATA = 5
private const val SETTINGS = 6
private const val BLOCK_SENT = 7
private const val ALL_SENT = 9

private const val SESSION_TIMEOUT_MS = 300_000L
private const val OPEN_TIMEOUT_MS = 40_000L // the watch has taken 14 s for one answer
private const val SILENCE_TIMEOUT_MS = 12_000L
private const val CLOSE_TIMEOUT_MS = 5_000L
private const val PAUSE_MS = 500L
private const val MAX_BLOCKS = 64 // about 18 hours of log

/** The watch cannot hand over runs now, e.g. because it shows its connection screen. */
class RunsBusy : IOException("the watch is busy")

/** A part of the watch's memory arrived damaged, twice. */
class DamagedPart : IOException("wrong checksum twice")

/** Something else needs the connection. What was saved so far stays saved. */
class RunsInterrupted : IOException("interrupted")

/** A run as read. Not [complete] if parts were missing or not understood; [blocks] has everything received. */
class RawRun(
    val slot: Int,
    val header: RunHeader,
    val samples: List<RunSample>,
    val laps: List<RunLap>,
    val complete: Boolean,
    val blocks: Map<String, ByteArray>,
)

/** CRC-16/KERMIT of [bytes] from [from] until [to]. */
fun crc16(bytes: ByteArray, from: Int, to: Int): Int {
    var c = 0
    for (i in from until to) {
        c = c xor (bytes[i].toInt() and 0xFF)
        repeat(8) { c = if (c and 1 == 1) (c shr 1) xor 0x8408 else c shr 1 }
    }
    return c
}

/**
 * Reads the runs [known] does not have, oldest first, handing each to [save] before reading the next. Stops
 * between blocks once [interrupted] says so. The watch may take 10 s to open the session; that is given up as soon as
 * [interruption] returns. Returns how many were saved.
 * With [lenient], a run with damaged parts is saved without them instead of failing. The session always ends with an abort,
 * so the watch keeps its runs as they are; it is not told which ones we have (design §9).
 * [opened] is called once the watch agrees to it, which it does not while it records a run. [leftOut] is called for
 * a run whose header made no sense or arrived damaged.
 */
suspend fun BulkIo.readRuns(
    known: suspend (Instant) -> Boolean,
    interrupted: () -> Boolean,
    note: (String) -> Unit,
    lenient: Boolean = false,
    opened: suspend () -> Unit = {},
    leftOut: () -> Unit = {},
    interruption: suspend () -> Unit = { awaitCancellation() },
    save: suspend (RawRun) -> Unit,
): Int = RunSession(this, interrupted, interruption, note, lenient, leftOut).run(known, opened, save)

private class RunSession(
    private val io: BulkIo,
    private val interrupted: () -> Boolean,
    private val interruption: suspend () -> Unit,
    private val note: (String) -> Unit,
    private val lenient: Boolean,
    private val leftOut: () -> Unit,
) {
    /** The connection was asked to be fast, which must be put back. */
    private var fast = false

    suspend fun run(known: suspend (Instant) -> Boolean, opened: suspend () -> Unit, save: suspend (RawRun) -> Unit): Int = try {
        // The reason for giving up must not be a cancellation, which would look like our own.
        withTimeoutOrNull(SESSION_TIMEOUT_MS) {
            open()
            opened()
            collect(known, save)
        } ?: throw IOException("runs took too long")
    } finally {
        withContext(NonCancellable) { close() }
    }

    private suspend fun collect(known: suspend (Instant) -> Boolean, save: suspend (RawRun) -> Unit): Int {
        val list = parseRunList(read(CATEGORY_LIST, LIST_ADDRESS, RUN_HEADER_SIZE))
        val new = mutableListOf<Triple<Int, RunHeader, ByteArray>>()
        for (slot in list.used.reversed()) {
            val block = readOrSkip(CATEGORY_HEADER, LIST_ADDRESS + RUN_HEADER_SIZE * (slot + 1), RUN_HEADER_SIZE)
            if (block == null) {
                leftOut()
                continue
            }
            val header = try {
                parseRunHeader(block)
            } catch (e: IllegalArgumentException) {
                note("runs: slot $slot left out, ${e.message}")
                leftOut()
                continue
            }
            if (!known(header.start)) {
                new += Triple(slot, header, block)
            } else if (list.used.size < RUN_SLOTS) {
                break // runs are saved oldest first, so we have all before this one, unless places are being reused
            }
        }
        for ((slot, header, block) in new.sortedBy { it.second.start }) {
            val blocks = linkedMapOf("header" to block)
            val log = chain(CATEGORY_LOG, "log", header.log, blocks)
            val laps = chain(CATEGORY_LAPS, "laps", header.laps, blocks)
            val complete = log.size == (header.log?.size ?: 0) && laps.size == (header.laps?.size ?: 0)
            save(RawRun(slot, header, parseSamples(log), parseLaps(laps), complete, blocks))
        }
        return new.size
    }

    /**
     * The data of all blocks from [first] on. Stops early at anything unsound; what came is kept in [blocks].
     * "Done" goes out only after the last one.
     */
    private suspend fun chain(category: Int, name: String, first: BlockRef?, blocks: MutableMap<String, ByteArray>): ByteArray {
        val data = ByteArrayOutputStream()
        val seen = mutableSetOf<Int>()
        var at = first?.address
        while (at != null && seen.size < MAX_BLOCKS && seen.add(at)) {
            val raw = readOrSkip(category, at, RUN_BLOCK_SIZE, more = true)
            if (raw == null) {
                at = null
                break
            }
            blocks["$name-${seen.size - 1}"] = raw
            val block = try {
                parseRunBlock(raw)
            } catch (e: IllegalArgumentException) {
                note("runs: $name stops early, ${e.message}")
                at = null
                break
            }
            data.write(block.data)
            at = block.next
        }
        if (seen.isNotEmpty()) io.request(command(DONE, category))
        return data.toByteArray().let { if (at in seen) ByteArray(0).also { note("runs: $name goes in circles") } else it }
    }

    private suspend fun open() {
        io.request(command(START, CATEGORY_SESSION))
        io.send(byteArrayOf(START.toByte(), 0, 0))
        var accepted = false
        var ready = false
        while (!accepted || !ready) {
            val p = unlessInterrupted { next(OPEN_TIMEOUT_MS) }
            val kind = p.bytes[0].toInt()
            if (kind == ABORT) throw IOException("runs refused")
            if (kind != START) continue
            if (p.isReply) {
                if (p.bytes.getOrNull(1)?.toInt() == CATEGORY_SESSION) accepted = true
            } else {
                if (p.bytes.getOrNull(1)?.toInt() != 0) throw RunsBusy()
                ready = true
            }
        }
        io.send(ByteArray(10).also { it[0] = DONE.toByte() })
        unlessInterrupted { answer(DONE, OPEN_TIMEOUT_MS) }
        fast = true
        io.send(bytes(DONE, 1, 0x18, 0, 0x18, 0, 0, 0, 0xDC, 5)) // the fast connection Casio's app asks for
        unlessInterrupted { answer(DONE, OPEN_TIMEOUT_MS) }
        io.send(ByteArray(14).also { it[0] = SETTINGS.toByte() })
        io.send(unlessInterrupted { answer(SETTINGS, OPEN_TIMEOUT_MS) }) // confirms the watch's own settings
        unlessInterrupted { answer(SETTINGS, OPEN_TIMEOUT_MS) }
    }

    /** Only for waiting: Android allows no other request while one of ours is on its way. */
    private suspend fun <T> unlessInterrupted(wait: suspend () -> T): T = coroutineScope {
        val watching = launch(start = CoroutineStart.UNDISPATCHED) {
            interruption()
            throw RunsInterrupted()
        }
        wait().also { watching.cancel() }
    }

    private suspend fun close() {
        if (fast) {
            runCatching {
                withTimeoutOrNull(2 * CLOSE_TIMEOUT_MS) { // in all, as there may be data still coming
                    io.send(ByteArray(10).also { it[0] = DONE.toByte() })
                    answer(DONE, CLOSE_TIMEOUT_MS)
                    io.send(bytes(DONE, 1, 0x30, 1, 0x40, 1, 4, 0, 0xDC, 5)) // back to the slow, saving one
                    answer(DONE, CLOSE_TIMEOUT_MS)
                }
            }
        }
        runCatching { io.request(command(ABORT, CATEGORY_SESSION)) }
    }

    private suspend fun readOrSkip(category: Int, address: Int, size: Int, more: Boolean = false): ByteArray? = try {
        read(category, address, size, more)
    } catch (e: DamagedPart) {
        if (!lenient) throw e
        note("runs: left out a damaged part")
        null
    }

    /** One part of the watch's memory, checked. Asks a second time if it arrived damaged. With [more], the caller says "done". */
    private suspend fun read(category: Int, address: Int, size: Int, more: Boolean = false): ByteArray {
        repeat(2) {
            delay(PAUSE_MS)
            if (interrupted()) throw RunsInterrupted()
            val part = check(receive(category, address, size), size)
            if (!more) io.request(command(DONE, category))
            if (part != null) return part
        }
        throw DamagedPart()
    }

    private suspend fun receive(category: Int, address: Int, size: Int): ByteArray {
        val expected = size + 2 * (size / checked(size))
        val raw = ByteArrayOutputStream()
        io.request(command(START, category, address, size))
        while (true) {
            val p = next(SILENCE_TIMEOUT_MS)
            val kind = p.bytes[0].toInt()
            if (kind == ABORT) throw IOException("the watch stopped the transfer")
            if (!p.isReply) {
                if (kind == DATA) raw.write(p.bytes, 1, p.bytes.size - 1)
                if (raw.size() > 2 * expected) {
                    io.request(command(ABORT, category)) // it listens to nothing else
                    throw IOException("the watch sent too much")
                }
            } else if (kind == BLOCK_SENT || kind == ALL_SENT) {
                io.request(command(kind, category))
                if (kind == ALL_SENT || raw.size() >= expected) return raw.toByteArray()
            }
        }
    }

    /** [raw] without its checksums and turned back from its inverted form; null if damaged. */
    private fun check(raw: ByteArray, size: Int): ByteArray? {
        val part = checked(size)
        if (raw.size != size + 2 * (size / part)) return null
        val plain = ByteArray(size)
        for (n in 0 until size / part) {
            val from = n * (part + 2)
            val sum = (raw[from + part].toInt() and 0xFF) or ((raw[from + part + 1].toInt() and 0xFF) shl 8)
            if (crc16(raw, from, from + part) != sum) return null
            for (i in 0 until part) plain[n * part + i] = raw[from + i].inv()
        }
        return plain
    }

    /** How many bytes each checksum covers. */
    private fun checked(size: Int) = if (size == RUN_HEADER_SIZE) 256 else 512

    /** The next data message of this [kind]. */
    private suspend fun answer(kind: Int, timeoutMs: Long = SILENCE_TIMEOUT_MS): ByteArray {
        while (true) {
            val p = next(timeoutMs)
            if (p.isReply) continue
            if (p.bytes[0].toInt() == ABORT) throw IOException("runs refused")
            if (p.bytes[0].toInt() == kind) return p.bytes
        }
    }

    private suspend fun next(timeoutMs: Long): BulkPacket {
        while (true) {
            val p = withTimeoutOrNull(timeoutMs) { io.next() } ?: throw IOException("no answer")
            if (p.bytes.isNotEmpty()) return p
        }
    }

    /** All 10 bytes matter: the watch takes a missing last one from its memory, and then may send without end. */
    private fun command(c: Int, category: Int, address: Int = 0, size: Int = 0) =
        bytes(c, category, address, address shr 8, address shr 16, address shr 24, size, size shr 8, size shr 16, size shr 24)

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
}
