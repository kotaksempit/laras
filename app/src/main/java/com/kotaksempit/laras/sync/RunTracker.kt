package com.kotaksempit.laras.sync

import com.kotaksempit.laras.data.DistanceCounter
import com.kotaksempit.laras.data.PathLog
import com.kotaksempit.laras.data.Point
import com.kotaksempit.laras.data.metresBetween
import com.kotaksempit.laras.data.storeJson
import com.kotaksempit.laras.protocol.RunCommand
import com.kotaksempit.laras.protocol.runDistance
import com.kotaksempit.laras.protocol.runNoLocation
import com.kotaksempit.laras.protocol.runReady
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import java.io.File

private const val START_TIMEOUT_MS = 3_000L
private const val SEND_EVERY_MS = 5_000L
private const val NO_POSITION_MS = 60_000L
private const val FRESH_POSITION_MS = 10_000L
private const val STILL_MS = 15 * 60_000L
private const val STILL_WITHIN_M = 50.0
private const val BLIND_MS = 30 * 60_000L
private const val AWAY_MS = 60 * 60_000L
private const val LONGEST_RUN_MS = 12 * 3_600_000L
private const val RESTORE_WITHIN_MS = 10 * 60_000L
private const val MOST_METRES = 0xFFFF

/** Follows the phone. */
interface Positions {
    /** Starts handing positions to [onPoint]. False if that is not possible, for whatever reason. */
    suspend fun start(onPoint: (Point) -> Unit): Boolean

    fun stop()
}

/**
 * What happens on the phone while a run is under way on the watch: answers its questions, follows the phone if
 * [mayFollow], records the path and sends the distance. If anything is in the way, the watch is told to measure
 * for itself. Notes contain distances but never positions. [state] outlives the process.
 */
class RunTracker(
    private val scope: CoroutineScope,
    private val nowMs: () -> Long,
    private val positions: Positions,
    private val mayFollow: suspend () -> Boolean,
    private val openPath: (start: Long) -> PathLog,
    private val state: File,
    private val note: (String) -> Unit,
) {
    @Serializable
    private data class Current(
        val startedMs: Long,
        val following: Boolean,
        val seenMs: Long,
        val watchMeasures: Boolean = false,
        val paused: Boolean = false,
        val stoppedByOwner: Boolean = false,
    )

    private val _underWay = MutableStateFlow(false)

    /** A run is being recorded on the watch, as far as we know: it does not always say when one ends. */
    val underWay: StateFlow<Boolean> = _underWay

    /** Guards everything but what [position] touches, which is guarded by `this`. */
    private val mutex = Mutex()
    private var send: suspend (ByteArray) -> Unit = {}
    private var ticker: Job? = null
    @Volatile private var startedMs = 0L

    /** The watch is to measure for itself. */
    @Volatile private var watchMeasures = false

    /** The owner does not want this run followed. */
    private var stoppedByOwner = false

    /** Since when the watch is out of reach; null while it is connected. */
    private var awaySinceMs: Long? = nowMs()

    /** The connection was gone during this run, so its end may have been missed. Stays so: a busy watch need not be recording. */
    @Volatile private var inDoubt = false

    /** What the watch still has to be told, because it could not be reached. */
    private var untold: ByteArray? = null
    private var sentMetres = 0L

    private var path: PathLog? = null
    private var counter = DistanceCounter()
    private var paused = false
    private var points = 0
    private var usableMs = 0L
    private var still: Pair<Point, Long>? = null

    private val following get() = synchronized(this) { path != null }

    /** The phone records the path of this run. */
    val isFollowing: Boolean get() = following

    /** One message from the watch. [send] writes to it, also later on, and may fail. */
    suspend fun command(c: RunCommand, send: suspend (ByteArray) -> Unit) = mutex.withLock {
        this.send = send
        if (awaySinceMs != null) awaySinceMs = nowMs() // heard, but only [connected] says that it stays
        when (c) {
            RunCommand.Start -> begin()
            RunCommand.Resume -> if (_underWay.value) resume() else begin()
            RunCommand.Pause -> {
                synchronized(this) {
                    paused = true
                    newPart()
                }
                if (_underWay.value) remember()
            }
            RunCommand.Stop -> finish("ended")
        }
        note("run: ${c.name.lowercase()}")
    }

    /**
     * The watch reported its condition and has runs. It does so after saving one, but also at other times, so this
     * ends only a run it measures itself: then it sends no stop, and nothing better will come.
     */
    suspend fun maybeSaved() = mutex.withLock { if (_underWay.value && watchMeasures) finish("probably saved") }

    /**
     * A run that began at least [minAgeMs] ago may have ended without our knowing: the watch measures it, or was out
     * of reach for a while. Only asking it for its runs tells: it refuses while it records.
     */
    fun mayBeOver(minAgeMs: Long) = _underWay.value && (watchMeasures || inDoubt) && nowMs() - startedMs >= minAgeMs

    /** Tells one run under way from another; null if there is none. */
    val running: Long? get() = if (_underWay.value) startedMs else null

    /** The watch hands out its runs, so the one that was [running] before asking is over. */
    suspend fun notRecording(asked: Long?) = mutex.withLock {
        if (asked != null && asked == running && (watchMeasures || inDoubt)) finish("the watch hands out its runs")
    }

    /** Ends everything, e.g. because the watch was forgotten. */
    suspend fun cancel() = mutex.withLock { if (_underWay.value) finish("cancelled") }

    /** Leaves the rest of the run to the watch, e.g. because the owner said so. */
    suspend fun stopFollowing() = mutex.withLock {
        if (!_underWay.value) return@withLock
        stoppedByOwner = true
        if (following) leaveToWatch("stopped by the owner") else remember()
    }

    /** Repeats what the watch missed, now that it is connected again. */
    suspend fun connected() = mutex.withLock {
        awaySinceMs = null
        untold?.let { tell(it) }
    }

    /** The connection to the watch is gone. */
    suspend fun disconnected() = mutex.withLock {
        if (awaySinceMs == null) awaySinceMs = nowMs()
        inDoubt = _underWay.value
    }

    /** Picks up a run that was under way when the app was closed. */
    suspend fun restore(send: suspend (ByteArray) -> Unit) = mutex.withLock {
        val c = runCatching { storeJson.decodeFromString<Current>(state.readText()) }.getOrNull() ?: return@withLock
        val now = nowMs()
        if (now - c.startedMs !in 0..LONGEST_RUN_MS) {
            state.delete()
            return@withLock
        }
        this.send = send
        startedMs = c.startedMs
        _underWay.value = true
        watchMeasures = c.watchMeasures
        stoppedByOwner = c.stoppedByOwner
        inDoubt = true
        sentMetres = 0
        if (c.following && now - c.seenMs <= RESTORE_WITHIN_MS && follow(again = true)) {
            note("run: followed again after a restart")
        } else if (!watchMeasures) {
            note("run: not followed again after a restart")
            tellNoLocation()
        }
        synchronized(this) { paused = c.paused }
        remember()
        startTicker()
    }

    private suspend fun begin() {
        if (_underWay.value) finish("replaced by a new one")
        startedMs = nowMs()
        _underWay.value = true
        sentMetres = 0
        stoppedByOwner = false
        inDoubt = awaySinceMs != null
        answer(follow(again = false))
        startTicker()
    }

    private suspend fun resume() {
        val now = nowMs()
        synchronized(this) { paused = false }
        val ok = if (following) {
            !watchMeasures || now - synchronized(this) { usableMs } <= FRESH_POSITION_MS
        } else {
            !stoppedByOwner && follow(again = true)
        }
        synchronized(this) {
            if (watchMeasures) sentMetres = counter.metres.toLong() // the watch has measured that itself
            usableMs = now
            still = null
        }
        answer(ok)
    }

    private suspend fun answer(ok: Boolean) {
        watchMeasures = !ok
        tell(if (ok) runReady() else runNoLocation())
        note(if (ok) "run: the phone measures" else "run: the watch measures")
        remember()
    }

    /** Starts following, [again] if this run was followed before. False if not allowed or not possible. */
    private suspend fun follow(again: Boolean): Boolean {
        val ok = try {
            mayFollow() && withTimeoutOrNull(START_TIMEOUT_MS) { positions.start(::position) } == true
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            note("run: cannot follow, ${e.javaClass.simpleName}")
            false
        }
        val log = if (ok) runCatching { openPath(startedMs / 1000) }.getOrNull() else null
        if (log == null) {
            positions.stop()
            return false
        }
        synchronized(this) {
            path = log
            counter = DistanceCounter()
            paused = false
            points = 0
            usableMs = nowMs()
            still = null
            if (again) newPart() // where the phone was in between is unknown
        }
        sentMetres = 0
        return true
    }

    /** The path goes on elsewhere. Caller holds `this`. A full disk must not end the run, here or below. */
    private fun newPart() {
        counter.pause()
        runCatching { path?.pause() }
    }

    /** Called for every position, on any thread. */
    private fun position(p: Point) = synchronized(this) {
        val log = path ?: return@synchronized
        if (p.usable) {
            usableMs = nowMs()
            val at = still
            if (at == null || metresBetween(at.first, p) > STILL_WITHIN_M) still = p to usableMs
        }
        if (paused) return@synchronized
        points++
        counter.add(p)
        runCatching { log.append(p) }
        Unit
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            while (true) {
                delay(SEND_EVERY_MS)
                mutex.withLock { tick() }
            }
        }
    }

    private suspend fun tick() {
        val now = nowMs()
        if (now - startedMs > LONGEST_RUN_MS) return finish("no end after 12 hours")
        untold?.let { tell(it) }
        if (!following) return
        val seen = synchronized(this) { usableMs }
        val stillSince = synchronized(this) { still?.second }
        if (stillSince != null && seen - stillSince >= STILL_MS) return leaveToWatch("in one place for 15 minutes")
        if (now - seen > BLIND_MS) return leaveToWatch("no position for 30 minutes")
        awaySinceMs?.let { if (now - it > AWAY_MS) return leaveToWatch("the watch is away for an hour") }
        remember()
        if (watchMeasures || synchronized(this) { paused }) return
        if (now - seen > NO_POSITION_MS) {
            // untested on the watch: whether it takes over in the middle of a run (design §12.2)
            note("run: no position, the watch measures from here")
            tellNoLocation()
            return remember()
        }
        val metres = (synchronized(this) { counter.metres }.toLong() - sentMetres).coerceAtMost(MOST_METRES.toLong())
        // untested on the watch: whether it counts these (design §12.1)
        if (metres > 0 && untold == null && attempt(runDistance(metres.toInt()))) sentMetres += metres
    }

    private suspend fun leaveToWatch(why: String) {
        note("run: no longer followed, $why; ${summary()}")
        unfollow() // first, as telling the watch can take a while
        if (!watchMeasures) tellNoLocation()
        remember()
    }

    private suspend fun tellNoLocation() {
        watchMeasures = true
        tell(runNoLocation())
    }

    /** Sends [message], again and again if need be, unless something newer replaces it. */
    private suspend fun tell(message: ByteArray) {
        val late = untold != null
        untold = if (attempt(message)) null else message
        if (untold != null && !late) note("run: the watch could not be told, trying again")
    }

    private fun finish(why: String) {
        note("run: over, $why; ${summary()}")
        unfollow()
        _underWay.value = false
        untold = null
        state.delete()
        ticker?.cancel()
        ticker = null
    }

    private fun unfollow() {
        positions.stop()
        synchronized(this) {
            path?.let { runCatching { it.close() } }
            path = null
        }
    }

    private fun summary() = synchronized(this) {
        if (path == null) "not followed" else "the phone measured ${counter.metres.toInt()} m over $points positions"
    }

    /** False if it did not reach the watch. */
    private suspend fun attempt(message: ByteArray): Boolean = try {
        send(message)
        true
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        false
    }

    private fun remember() {
        val c = synchronized(this) { Current(startedMs, path != null, usableMs, watchMeasures, paused, stoppedByOwner) }
        runCatching { state.writeText(storeJson.encodeToString(c)) }
    }
}
