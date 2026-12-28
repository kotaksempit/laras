package com.kotaksempit.laras.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/** What the watch says about its run timer (`48`). */
enum class RunCommand(val code: Int) { Start(0), Stop(1), Resume(6), Pause(7) }

fun runCommand(value: ByteArray): RunCommand? =
    if (value.size < 2 || value[0].toInt() != Cls.RUN) null else RunCommand.entries.find { it.code == value[1].toInt() }

/** Whether the watch says it holds runs, from its condition (`28`); null if [value] does not tell. */
fun holdsRuns(value: ByteArray): Boolean? =
    if (value.size < 9 || value[0].toInt() != Cls.CONDITION) null else value[7].toInt() != 0

/** From `3D`: true once the watch allows transfers, false while its own settings are open. Null for anything else. */
fun readyForTransfer(value: ByteArray): Boolean? = when {
    value.size < 2 || value[0].toInt() != Cls.READINESS -> null
    value[1].toInt() in 0x00..0x02 -> true
    value[1].toInt() in 0x10..0x1F -> false
    else -> null
}

/** Answer to start and resume: the phone measures the distance and will send it. */
fun runReady(): ByteArray = runMessage(3, 0)

/** Answer to start and resume: the watch measures the distance itself. Unanswered, it records none. */
fun runNoLocation(): ByteArray = runMessage(4, 0)

/** Whole [metres] covered since the last such message. */
fun runDistance(metres: Int): ByteArray {
    require(metres in 1..0xFFFF) { "distance out of range" }
    return runMessage(5, metres)
}

private fun runMessage(command: Int, metres: Int): ByteArray = intArrayOf(
    Cls.RUN, command, 0x00, 0xC8, 0x00, 0x14, 0x0A,
    metres and 0xFF, metres shr 8,
    0x34, 0x01, 0x40, 0x01, 0x01, 0x00, 0xDC, 0x05,
).map { it.toByte() }.toByteArray()

const val RUN_SLOTS = 100
const val RUN_HEADER_SIZE = 256
const val RUN_BLOCK_SIZE = 4096
private const val COLLECTED_AT = 138
private const val BLOCK_DATA_AT = 16
private const val SAMPLE_SIZE = 7
private const val LAP_SIZE = 19

/** Which of the watch's places hold a run, and which of those were already collected. */
class RunList(val used: List<Int>, val collected: List<Int>)

/** Where a run's data starts, and its size in bytes over all blocks. */
data class BlockRef(val address: Int, val size: Int)

/** A stored run. What the watch did not record is null; it writes 0 there. */
class RunHeader(
    val start: Instant,
    /** When the run was ended, pauses included. */
    val end: Instant,
    val distanceKm: Double?,
    /** Without pauses. */
    val duration: Duration,
    /** Per kilometre. */
    val pace: Duration?,
    val kcal: Int?,
    val cadence: Int?,
    val log: BlockRef?,
    val laps: BlockRef?,
)

class RunBlock(val data: ByteArray, val next: Int?)

/** One line of the log, every 2 s. [at] counts from the start, pauses included. */
data class RunSample(val at: Duration, val pace: Duration?, val cadence: Int)

data class RunLap(val km: Double, val duration: Duration, val pace: Duration?, val kcal: Int, val cadence: Int)

/** In the watch's lists a clear bit means yes. */
fun parseRunList(block: ByteArray): RunList {
    require(block.size == RUN_HEADER_SIZE) { "run list of ${block.size} bytes" }
    fun clear(from: Int) = (0 until RUN_SLOTS).filter { block[from + it / 8].toInt() shr (it % 8) and 1 == 0 }
    return RunList(clear(0), clear(COLLECTED_AT))
}

/** Throws [IllegalArgumentException] if the times make no sense. */
fun parseRunHeader(block: ByteArray): RunHeader {
    require(block.size == RUN_HEADER_SIZE) { "run header of ${block.size} bytes" }
    val start = block.utc(149)
    val end = block.utc(156)
    require(end >= start) { "the run ends before it starts" }
    return RunHeader(
        start = start,
        end = end,
        distanceKm = block.float(171).takeIf { it > 0 },
        duration = block.hms(175),
        pace = block.pace(178),
        kcal = block.u16(180).takeIf { it > 0 },
        cadence = block.u8(184).takeIf { it > 0 },
        log = block.ref(address = 163, size = 132),
        laps = block.ref(address = 167, size = 140),
    )
}

fun parseRunBlock(block: ByteArray): RunBlock {
    require(block.size == RUN_BLOCK_SIZE) { "run block of ${block.size} bytes" }
    val used = block.u16(1)
    require(used <= RUN_BLOCK_SIZE - BLOCK_DATA_AT) { "run block claims $used bytes" }
    return RunBlock(block.copyOfRange(BLOCK_DATA_AT, BLOCK_DATA_AT + used), block.i32(6).takeIf { it != -1 })
}

/** [data] is that of all log blocks, joined. A part of a line at the end is ignored. */
fun parseSamples(data: ByteArray): List<RunSample> = (0..data.size - SAMPLE_SIZE step SAMPLE_SIZE).map {
    RunSample(at = data.hms(it), pace = data.pace(it + 3), cadence = data.u8(it + 5))
}

/** [data] is that of all lap blocks, joined. */
fun parseLaps(data: ByteArray): List<RunLap> = (0..data.size - LAP_SIZE step LAP_SIZE).map {
    RunLap(
        km = data.float(it + 1),
        duration = data.hms(it + 8),
        pace = data.pace(it + 11),
        kcal = data.u16(it + 13),
        cadence = data.u8(it + 17),
    )
}

private fun ByteArray.u8(at: Int) = this[at].toInt() and 0xFF
private fun ByteArray.u16(at: Int) = u8(at) or (u8(at + 1) shl 8)
private fun ByteArray.i32(at: Int) = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).getInt(at)

/** 0 for anything that cannot be a distance. */
private fun ByteArray.float(at: Int): Double =
    ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).getFloat(at).let { if (it.isFinite() && it > 0) it.toDouble() else 0.0 }

/** Hour, minute, second, one byte each. The hour is not yet seen on a run of an hour or more. */
private fun ByteArray.hms(at: Int): Duration = Duration.ofSeconds(u8(at) * 3600L + u8(at + 1) * 60 + u8(at + 2))

private fun ByteArray.pace(at: Int): Duration? = Duration.ofSeconds(u8(at) * 60L + u8(at + 1)).takeIf { !it.isZero }

private fun ByteArray.ref(address: Int, size: Int): BlockRef? {
    val a = i32(address)
    val n = i32(size)
    return if (n <= 0 || a <= 0) null else BlockRef(a, n)
}

/** Year, century, month, day, hour, minute, second, as decimal digits. */
private fun ByteArray.utc(at: Int): Instant {
    val d = (at until at + 7).map {
        val b = u8(it)
        require(b shr 4 < 10 && b and 0xF < 10) { "not a date" }
        (b shr 4) * 10 + (b and 0xF)
    }
    return try {
        LocalDateTime.of(d[1] * 100 + d[0], d[2], d[3], d[4], d[5], d[6]).toInstant(ZoneOffset.UTC)
    } catch (e: DateTimeException) {
        throw IllegalArgumentException("not a date", e)
    }
}
