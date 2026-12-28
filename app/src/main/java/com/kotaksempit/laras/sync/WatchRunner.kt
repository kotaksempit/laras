package com.kotaksempit.laras.sync

import com.kotaksempit.laras.data.AlarmDto
import com.kotaksempit.laras.data.PendingEdits
import com.kotaksempit.laras.data.StatusStore
import com.kotaksempit.laras.data.StepStore
import com.kotaksempit.laras.data.SyncLogEntry
import com.kotaksempit.laras.data.WatchRecord
import com.kotaksempit.laras.data.WatchId
import com.kotaksempit.laras.data.WatchSnapshot
import com.kotaksempit.laras.data.WatchStore
import com.kotaksempit.laras.data.toDto
import com.kotaksempit.laras.protocol.Alarm
import com.kotaksempit.laras.protocol.Cls
import com.kotaksempit.laras.protocol.TextLimits
import com.kotaksempit.laras.protocol.encodeMessage
import com.kotaksempit.laras.protocol.encodeRemoval
import com.kotaksempit.laras.protocol.pieces
import com.kotaksempit.laras.protocol.takesMessages
import com.kotaksempit.laras.protocol.Reason
import com.kotaksempit.laras.protocol.RunCommand
import com.kotaksempit.laras.protocol.StepRecord
import com.kotaksempit.laras.protocol.Profile
import com.kotaksempit.laras.protocol.Setting
import com.kotaksempit.laras.protocol.findPhone
import com.kotaksempit.laras.protocol.given
import com.kotaksempit.laras.protocol.TideSetting
import com.kotaksempit.laras.protocol.TimerSet
import com.kotaksempit.laras.protocol.WatchModel
import com.kotaksempit.laras.protocol.ZoneEdits
import com.kotaksempit.laras.protocol.asSent
import com.kotaksempit.laras.protocol.holdsRuns
import com.kotaksempit.laras.protocol.mergeAlarms
import com.kotaksempit.laras.protocol.Hand
import com.kotaksempit.laras.protocol.STATUS_LOG_SIZE
import com.kotaksempit.laras.protocol.parseStatusLog
import com.kotaksempit.laras.protocol.parseSteps
import com.kotaksempit.laras.protocol.readyForTransfer
import com.kotaksempit.laras.protocol.runCommand
import com.kotaksempit.laras.protocol.units
import com.kotaksempit.laras.zone.CityTables
import com.kotaksempit.laras.zone.zoneStamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.dropWhile

private const val KEEPALIVE_MS = 120_000L
private const val TIME_WRITE_SETTLE_MS = 1_000L
private const val RETRY_MS = 30_000L
private const val MAX_RETRY_MS = 900_000L

/** The same for a watch that was lost while connecting: at the edge of range the next attempt may well do. */
private const val MAX_LOST_RETRY_MS = 180_000L

/** How long the watch looks for the phone, with some to spare. */
private const val SEARCH_MS = 35_000L

/** A connection ended sooner than this into a search was not ended by the owner. */
private const val SEARCH_SETTLE_MS = 3_000L

/** Steps read more recently than this are fresh enough to show. */
const val STEPS_FRESH_MS = 300_000L

/** On the watch's own connections, its log is read once a day, as in Casio's app: that is a little less, as they are at fixed times. */
private const val STATUS_AUTO_MS = 20 * 3_600_000L

private const val RUN_LOOK_EVERY_MS = 6 * 3_600_000L
private const val RUN_SAVE_MS = 15_000L
private const val RUN_RETRY_MS = 600_000L
private const val RUN_ATTEMPTS = 3

/** How often to ask during a run whether it is over, as the watch does not always say so. */
private const val RUN_ASK_MS = 180_000L
private const val AFTER_EDIT_MS = 1_000L
/** The watch may still be opening the session that was broken off; it takes up to 10 s. */
private const val AFTER_BROKEN_OPENING_MS = 15_000L

/** The watch may take no port while it shows its own tide screen, so give the owner time to leave that. */
private const val TIDE_ATTEMPTS = 6
private const val TIDE_RETRY_MS = 10_000L
private const val SETTINGS_RETRY_MS = 30_000L

/** In case we miss that the watch's own settings were closed. */
private const val SETTINGS_BUSY_MS = 300_000L
private const val AFTER_BUSY_MS = 1_000L

/** Longer than the pages wait for another tap, so that the watch of the page is served first. */
private const val SHARED_SETTLE_MS = 1_000L

/** The watch says when it takes messages, a few seconds after connecting. In case we miss that. */
private const val MESSAGES_WAIT_MS = 15_000L

/** Between writes, as Casio's app does. If the connection ends within this time, the last one may not have arrived. */
private const val MESSAGE_GAP_MS = 500L
private const val MESSAGES_RETRY_MS = 30_000L

/** How far it is with a hand that is put right, see [WatchRunner.adjust]. */
enum class HandStep {
    /** On its way, or looked for. */
    Moving,

    /** It is where the watch thinks it should be, and can be moved. */
    Ready,

    /** The watch found the place of the main dial's hands. */
    Found,
    NotFound,

    /** The watch does not answer. */
    Lost,
}

/** What a runner needs to follow runs on the watch and to collect them. */
class Runs(
    val tracker: RunTracker,
    val known: suspend (Instant) -> Boolean,
    val save: suspend (RawRun) -> Unit,
    /** Called when every run of the watch has been looked through, new ones or not. */
    val onRead: suspend () -> Unit = {},
    /** Called when new runs were saved. */
    val onNew: () -> Unit,
)

/**
 * Owns one watch: its connection, sync sessions and edits. Runners share nothing but [store], so one watch
 * never blocks another. [clock] must report the phone's current zone on every call.
 */
class WatchRunner(
    val id: WatchId,
    private val scope: CoroutineScope,
    private val store: WatchStore,
    private val tables: CityTables,
    private val clock: Clock,
    private val uiVisible: StateFlow<Boolean>,
    private val note: (String) -> Unit,
    /** Where steps go, for a model that counts them. [onSteps] is called after each successful read. */
    private val steps: StepStore? = null,
    private val onSteps: () -> Unit = {},
    /** For a model that records runs. */
    runs: Runs? = null,
    /** What to send for a tide port, by its number; null if there is no such port. */
    private val tideRecord: suspend (Int) -> ByteArray? = { null },
    /** The watch starts (true) or ends (false) looking for the phone. */
    private val find: (Boolean) -> Unit = {},
    /** The notifications of the phone that the watch may show; null while they are not known. */
    private val phone: StateFlow<List<PhoneMessage>?> = MutableStateFlow(null),
    /** For a model that keeps a log of its condition. */
    private val status: StatusStore? = null,
    private val newLink: (address: String) -> WatchLink,
) {
    val model: WatchModel = id.model
    private val _connected = MutableStateFlow(false)

    /** True while a session is open and edits go straight to the watch. */
    val connected: StateFlow<Boolean> = _connected

    @Volatile private var current: WatchLink? = null
    private var single: Job? = null
    private var loop: Job? = null
    private val wakes = Channel<Unit>(Channel.CONFLATED)

    /** Bluetooth came back; ends a direct attempt too. */
    private val restarts = Channel<Unit>(Channel.CONFLATED)

    /** Guards [live] and [link], and keeps edits, refreshes and keepalives from interleaving. */
    private val session = Mutex()
    private var live: SyncSession? = null
    private var link: WatchLink? = null

    /** The zones the watch last accepted, see [zones]. */
    private var sentZone: String? = null

    /** The watch looks for the phone. */
    private val searching = MutableStateFlow(false)

    /** The watch may take changes without keeping them. */
    private val keepsNothing get() = _watchBusy.value || searching.value

    private val runs = runs?.takeIf { model.recordsRuns }

    /** Handled apart from the connection they came over, so that losing it cannot leave one half done. */
    private val runCommands = Channel<RunCommand>(Channel.UNLIMITED)

    /** There may be new runs. Stays true until they have been read, over any number of connections. */
    @Volatile private var runsDue = true
    private val runLooks = Channel<Unit>(Channel.CONFLATED)
    private var runLookSoon: Job? = null
    private var runLookAtMs: Long? = null

    /** Null while the watch has not said. */
    private val ready = MutableStateFlow<Boolean?>(null)

    /** Whether the watch takes messages now; null while it has not said. */
    private val takes = MutableStateFlow<Boolean?>(null)
    private val messageLooks = Channel<Unit>(Channel.CONFLATED)
    private var lastMessage = 0

    /** Work that should not wait for a long read. */
    private val urgent = MutableStateFlow(0)

    init {
        this.runs?.let { r ->
            scope.launch {
                for (c in runCommands) {
                    r.tracker.command(c, ::tell)
                    if (c == RunCommand.Stop) lookForRunsSoon()
                }
            }
            scope.launch {
                var before = false
                r.tracker.underWay.collect { now -> // also when one ends without a word from the watch
                    if (before && !now) lookForRunsSoon()
                    before = now
                }
            }
            scope.launch {
                r.tracker.underWay.collectLatest { now ->
                    while (now) {
                        delay(RUN_ASK_MS)
                        if (r.tracker.mayBeOver(RUN_ASK_MS)) runLooks.trySend(Unit)
                    }
                }
            }
            scope.launch { _connected.collect { if (it) r.tracker.connected() else r.tracker.disconnected() } }
        }
    }

    /** Writes to whichever connection is up, but not before it is synced, as Casio's app does. */
    suspend fun tell(message: ByteArray) {
        val link = current
        if (link == null || !_connected.value) throw IOException("not connected")
        link.write(message)
    }

    /** Collects what the watch says by itself while [block] uses its [link]. */
    private suspend fun <T> listening(link: WatchLink, block: suspend () -> T): T {
        val r = runs
        val talks = r != null || model.hasProfile // the others only ever look for the phone
        ready.value = null
        takes.value = null
        searching.value = false
        _watchBusy.value = false
        return coroutineScope {
            val listener = launch {
                launch { // it does not always say that it is over
                    searching.collectLatest { on ->
                        if (on) {
                            delay(SEARCH_MS)
                            searching.value = false
                        }
                    }
                }
                link.events.collect { value ->
                    if (model.showsMessages && value[0].toInt() == Cls.READINESS) {
                        noticeMessageSettings(value) // first, as they may have just been turned on
                        takesMessages(value)?.let { takes.value = it }
                    }
                    if (talks) readyForTransfer(value)?.let {
                        ready.value = it
                        if (it && _watchBusy.value) settingsLeft.trySend(Unit)
                        _watchBusy.value = !it
                    }
                    findPhone(value)?.let {
                        note(if (it) "find phone" else "find phone: over")
                        searching.value = it
                        find(it)
                        if (!it) settingsLeft.trySend(Unit) // until then it may have kept nothing either
                    }
                    if (r == null) return@collect
                    runCommand(value)?.let { runCommands.send(it) }
                    if (holdsRuns(value) == true) {
                        r.tracker.maybeSaved()
                        lookForRunsSoon()
                    }
                }
            }
            try {
                block()
            } finally {
                listener.cancel()
                _watchBusy.value = false
                _profileNotKept.value = false
            }
        }
    }

    /** The watch takes a moment to save a run. */
    @Synchronized
    private fun lookForRunsSoon() {
        runsDue = true
        runLookSoon?.cancel()
        runLookSoon = scope.launch {
            delay(RUN_SAVE_MS)
            runLooks.trySend(Unit)
        }
    }

    /** The system saw this watch nearby. */
    @Synchronized
    fun appeared() {
        if (model.alwaysConnected || loop?.isActive == true) {
            startLoop()
            wake()
        } else if (single?.isActive != true) {
            single = scope.launch { runOnce() }
        }
    }

    /** Connects, syncs, holds and reconnects until the watch is forgotten or paired elsewhere. */
    @Synchronized
    fun startLoop() {
        if (loop?.isActive == true) return
        val before = single
        loop = scope.launch {
            before?.join()
            runLoop()
        }
    }

    /** Restarts a connection attempt that is waiting, e.g. because Bluetooth was switched off and on. */
    fun wake() {
        wakes.trySend(Unit)
    }

    /** Bluetooth is back. Any attempt still running began without it and can only time out, so start a new one. */
    fun bluetoothOn() {
        restarts.trySend(Unit)
        wake()
    }

    /** Bluetooth went off. The system does not always report the lost connection, so close it here. */
    fun linkLost() {
        current?.close()
    }

    /** Ends all activity for this watch and closes its link; with [atOnce], without waiting for what it is doing. */
    suspend fun stop(atOnce: Boolean = false) {
        val jobs = synchronized(this) { listOfNotNull(single, loop) }
        if (atOnce) {
            jobs.forEach { it.cancel() } // first, or it would connect again
            current?.close()
        }
        jobs.forEach { it.cancelAndJoin() }
        session.withLock { } // let an edit that was under way finish its bookkeeping
    }

    private suspend fun runOnce() {
        val record = store.record(id) ?: return
        if (record.snapshot.needsRepair) return
        val link = newLink(record.address).also { current = it }
        try {
            listening(link) {
                link.connect(autoConnect = false)
                runSession(link, record)
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            log(-1, "connect failed: ${e.message}")
        } finally {
            link.close()
        }
    }

    private suspend fun runLoop() {
        var direct = true
        var retry = RETRY_MS
        while (true) {
            val record = store.record(id) ?: return
            if (record.snapshot.needsRepair) return
            val link = newLink(record.address).also { current = it }
            var ok = false
            var woken = false
            var outOfRange = false
            var lost = false
            try {
                listening(link) {
                    if (direct) {
                        outOfRange = true
                        restarts.tryReceive() // from before this attempt
                        woken = wokenDuring({ !link.isConnected.value }, restarts) { link.connect(autoConnect = false) }
                        outOfRange = false
                    } else {
                        woken = wokenDuring({ !link.isConnected.value }) { link.connect(autoConnect = true) }
                    }
                    if (!woken) {
                        ok = runSession(link, record)
                        if (ok) link.isConnected.first { !it }
                        while (wakes.tryReceive().isSuccess) { /* arrived while connected, so already answered */ }
                    }
                }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                note("connection: ${e.message}")
            } finally {
                lost = !link.isConnected.value && !link.endedByWatch
                link.close()
            }
            if (ok) retry = RETRY_MS
            // A failed direct attempt goes straight on to a waiting one; anything else that fails backs off.
            if (!ok && !woken && !outOfRange) {
                if (lost) retry = retry.coerceAtMost(MAX_LOST_RETRY_MS)
                woken = wokenDuring { delay(retry) }
                retry = if (woken) RETRY_MS else (retry * 2).coerceAtMost(MAX_RETRY_MS)
            }
            direct = woken
        }
    }

    /**
     * Runs [block]; true if [wake] was called first, in which case [block] was cancelled. Wake-ups are ignored
     * while [interruptible] is false, i.e. once the radio link is up and only being set up.
     */
    private suspend fun wokenDuring(interruptible: () -> Boolean = { true }, by: ReceiveChannel<Unit> = wakes, block: suspend () -> Unit): Boolean =
        coroutineScope {
            val work = async { block() }
            var woken: Boolean? = null
            while (woken == null) {
                woken = select {
                    work.onAwait { false }
                    by.onReceive { if (interruptible()) true else null }
                }
            }
            if (woken) work.cancelAndJoin()
            woken
        }

    /** One sync on a connected [link], then holds it as the model requires. False if the sync failed. */
    private suspend fun runSession(link: WatchLink, record: WatchRecord): Boolean {
        val pending = record.pending
        val firstPairing = record.snapshot.lastSyncEpochMs == null
        val session = SyncSession(link, tables, clock, store.appId(), model)
        val from = clock.instant()
        when (val r = session.run(firstPairing, pending, record.snapshot.zones)) {
            is SessionResult.Synced -> {
                sentZone = zones(from, r.wtCity)
                this.session.withLock { // not in the middle of an edit
                    store.updatePending(id) { p ->
                        val sent = r.alarmsApplied && p.alarms == pending.alarms
                        p.copy(
                            alarms = p.alarms.takeUnless { sent },
                            alarmsChanged = p.alarmsChanged.takeUnless { sent },
                            wtCity = p.wtCity.takeIf { it != r.wtCity },
                            autoAdjust = p.autoAdjust.takeIf { !r.appliedPending || it != pending.autoAdjust },
                        )
                    }
                    val waiting = store.record(id)?.pending ?: PendingEdits()
                    store.updateSnapshot(id) {
                        it.copy(
                            lastSyncEpochMs = clock.millis(),
                            lastResult = "synced",
                            // Edits still waiting stay on screen instead of what the watch had.
                            alarmsAtMs = clock.millis(),
                            alarms = (waiting.alarms?.let { a -> mergeAlarms(r.alarms, a.map { it.toAlarm() }, waiting.alarmsChanged) } ?: r.alarms).map { a -> a.toDto() },
                            wtCity = waiting.wtCity ?: r.wtCity,
                            autoAdjust = waiting.autoAdjust ?: r.autoAdjust ?: it.autoAdjust,
                            needsRepair = false,
                            zones = r.zones,
                            battery = r.battery ?: it.battery,
                        )
                    }
                }
                log(r.reason, "synced")
                if (record.snapshot.handsOut) putHandsBack(session)
                if (firstPairing && model.bondAfterPairing) note("bonded: ${link.ensureBonded()}")
                when {
                    model.alwaysConnected -> holdUntilDropped(link, session, tried = pending)
                    r.reason == Reason.AUTO || r.reason == Reason.GET_TIME -> {
                        this.session.withLock { readStatus(link, STATUS_AUTO_MS) }
                        delay(TIME_WRITE_SETTLE_MS)
                    }
                    // A city is not even tried while it is on the main dial.
                    else -> holdWhileVisible(link, session, tried = if (r.zones?.worldOnMain == true) pending.copy(wtCity = null) else pending)
                }
                return true
            }
            SessionResult.Mismatch -> {
                store.updateSnapshot(id) { it.copy(needsRepair = true, lastResult = "paired with another app") }
                log(-1, "app id mismatch")
                return false
            }
            SessionResult.FindPhone -> {
                log(Reason.FIND_PHONE, "find phone")
                searching.value = true
                find(true)
                if (model.alwaysConnected) holdUntilDropped(link, session, tried = pending) else holdWhileSearching(link)
                return true
            }
            is SessionResult.Failed -> {
                store.updateSnapshot(id) { it.copy(lastResult = "failed at ${r.step}") }
                log(-1, "failed at ${r.step}: ${r.cause.message}")
                return false
            }
        }
    }

    /** True if the watch stopped looking for the phone, or the connection was lost, [withinMs]. */
    private suspend fun searchEnds(link: WatchLink, withinMs: Long): Boolean =
        withTimeoutOrNull(withinMs) { combine(searching, link.isConnected) { on, up -> on && up }.first { !it } } != null

    /**
     * The owner silences the phone with a button of the watch. That is a message on the GBX-100 (see [listening]);
     * untested on the MTG-B4000: whether it sends that too, or ends the connection.
     */
    private suspend fun holdWhileSearching(link: WatchLink) {
        if (searchEnds(link, SEARCH_SETTLE_MS) || !searchEnds(link, SEARCH_MS - SEARCH_SETTLE_MS)) return
        note("find phone: over, connection ${if (link.isConnected.value) "up" else if (link.endedByWatch) "ended by the watch" else "lost"}")
        if (link.endedByWatch) find(false)
    }

    /** Sends what was changed on another watch or for it, once no more changes follow. [before]: what was shared when this began. */
    @OptIn(FlowPreview::class)
    private suspend fun followOthers(before: Any) {
        if (!model.hasProfile) return
        store.shared.dropWhile { it == before }.debounce(SHARED_SETTLE_MS).collect {
            session.withLock { // not worth breaking off a run read
                val s = live ?: return@withLock
                val r = store.record(id) ?: return@withLock
                val settings = r.pending.settings.isNotEmpty()
                val units = r.snapshot.unitsDue != null
                when {
                    !settings && !units -> Unit
                    keepsNothing -> settingsUnsent.trySend(Unit)
                    else -> {
                        if (settings) sendWaitingSettings(s)
                        if (units) syncProfile(s)
                    }
                }
            }
        }
    }

    private suspend fun holdUntilDropped(link: WatchLink, s: SyncSession, tried: PendingEdits) {
        val shared = store.shared.first()
        whileLive(link, s, tried) { stayConnected(link, shared) }
    }

    private suspend fun stayConnected(link: WatchLink, shared: Any) {
        if (searching.value) { // it was not synced, and may keep nothing yet
            combine(searching, link.isConnected) { on, up -> on && up }.first { !it }
            if (link.isConnected.value) {
                urgently {
                    live?.let {
                        resend(it, zonesToo = true)
                        applyPending(it, PendingEdits())
                    }
                }
            }
        }
        coroutineScope {
            val tide = launch(start = CoroutineStart.UNDISPATCHED) { deliverTide() }
            val person = launch(start = CoroutineStart.UNDISPATCHED) {
                store.person.distinctUntilChanged().collect {
                    _profileNotKept.value = false
                    syncProfile()
                }
            }
            readSteps()
            val form = messageForm() // before the look for runs, which would keep it waiting
            val messages = launch { deliverMessages(link, form) }
            val collector = launch { collectRuns() }
            val settings = launch { resendSettings() }
            val others = launch { followOthers(before = shared) }
            val left = launch {
                lookAtSettings()
                for (again in settingsLeft) { // something may have been changed there
                    delay(AFTER_BUSY_MS)
                    session.withLock { // not worth breaking off a run read
                        live?.let { s ->
                            syncProfile(s)
                            lookAtAlarms(s)
                        }
                    }
                    lookAtSettings()
                }
            }
            link.isConnected.first { !it }
            collector.cancel()
            settings.cancel()
            messages.cancel()
            person.cancel()
            others.cancel()
            left.cancel()
            tide.cancel()
        }
    }

    /** Fetches runs when there may be new ones, for as long as the connection lasts. */
    private suspend fun collectRuns() {
        val r = runs ?: return
        val age = runLookAtMs?.let { clock.millis() - it }
        if (runsDue || age == null || age !in 0 until RUN_LOOK_EVERY_MS) runLooks.trySend(Unit)
        for (look in runLooks) {
            var failures = 0
            while (failures < RUN_ATTEMPTS) {
                val asking = clearToLook(r)
                // What the watch says from here on counts, even if it overtakes a refusal.
                ready.value = null
                runsDue = false
                var done = false
                var opened = false
                try {
                    val lenient = failures == RUN_ATTEMPTS - 1
                    var leftOut = lenient
                    if (!readRuns(r, lenient, { opened = true }) { leftOut = true }) break
                    runLookAtMs = clock.millis()
                    done = true
                    if (!leftOut) r.onRead()
                    break
                } catch (e: RunsBusy) {
                    note("runs: the watch is busy")
                    if (asking) break // still recording, or not ready yet; until the next time
                    withTimeoutOrNull(RUN_RETRY_MS) { ready.first { it == true } }
                } catch (e: RunsInterrupted) {
                    delay(if (opened) AFTER_EDIT_MS else AFTER_BROKEN_OPENING_MS)
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    note("runs: not read, ${e.message}")
                    failures++
                    runsDue = true // the wait may not be survived
                    delay(RUN_RETRY_MS)
                } finally {
                    if (!done) runsDue = true
                }
            }
        }
    }

    /** Waits until the runs may be asked for. True if that is only to find out whether the one under way is over. */
    private suspend fun clearToLook(r: Runs): Boolean {
        while (!r.tracker.mayBeOver(RUN_ASK_MS)) {
            val clear = combine(r.tracker.underWay, ready) { running, ready -> !running && ready != false }
            if (withTimeoutOrNull(RUN_ASK_MS) { clear.first { it } } != null) return false
        }
        return true
    }

    /** Takes the connection for [block], ahead of a run read under way. */
    private suspend fun <T> urgently(block: suspend () -> T): T {
        urgent.update { it + 1 }
        var waiting = true
        try {
            return session.withLock {
                urgent.update { it - 1 }
                waiting = false
                block()
            }
        } finally {
            if (waiting) urgent.update { it - 1 }
        }
    }

    /** False if there is no session to read them in. */
    private suspend fun readRuns(r: Runs, lenient: Boolean, opened: () -> Unit, leftOut: () -> Unit): Boolean {
        var new = 0
        try {
            session.withLock {
                val link = link ?: return false
                val asked = r.tracker.running
                link.bulk {
                    readRuns(
                        r.known,
                        interrupted = { urgent.value > 0 || r.tracker.underWay.value },
                        note,
                        lenient,
                        opened = {
                            opened()
                            r.tracker.notRecording(asked)
                        },
                        leftOut,
                        interruption = { combine(urgent, r.tracker.underWay) { n, running -> n > 0 || running }.first { it } },
                    ) {
                        r.save(it)
                        new++
                    }
                }
            }
        } finally {
            if (new > 0) {
                note("runs: $new new")
                r.onNew()
            }
        }
        if (new == 0) note("runs: none new")
        return true
    }

    /** Keeps a button-press connection open while the app is on screen, then ends it politely. */
    private suspend fun holdWhileVisible(link: WatchLink, s: SyncSession, tried: PendingEdits) = whileLive(link, s, tried) {
        session.withLock { readStatus(link) }
        val end = merge(uiVisible.filter { !it }, link.isConnected.filter { !it })
        while (uiVisible.value && link.isConnected.value) {
            if (withTimeoutOrNull(KEEPALIVE_MS) { end.first() } != null) break
            if (session.withLock { s.keepAlive() } != null) break
        }
        if (link.isConnected.value) session.withLock {
            putBack(s)
            s.terminate()
        }
    }

    /**
     * Opens [s] for edits during [block], first applying any made while it was syncing. Those in [tried] were
     * already refused by this connection's sync and wait for the next one, so a refusal cannot cause a loop.
     */
    private suspend fun whileLive(link: WatchLink, s: SyncSession, tried: PendingEdits, block: suspend () -> Unit) {
        try {
            session.withLock {
                live = s
                this.link = link
                if (!searching.value) applyPending(s, tried)
            }
            _connected.value = true
            block()
        } finally {
            _connected.value = false
            withContext(NonCancellable) {
                session.withLock {
                    live = null
                    this@WatchRunner.link = null
                    handsOut = false // what is stored about it stays
                }
            }
        }
    }

    private suspend fun applyPending(s: SyncSession, tried: PendingEdits) {
        val pending = store.record(id)?.pending ?: return
        var ok = true
        pending.alarms?.takeIf { it != tried.alarms }?.let { dto ->
            if (sendAlarms(s, dto, pending.alarmsChanged)) {
                store.updatePending(id) { it.copy(alarms = null, alarmsChanged = null) }
            } else {
                ok = false
            }
        }
        if (pending.zones.worldOnMain == false) sendZones(s, ZoneEdits(worldOnMain = false)) // makes room for a new city
        pending.wtCity?.takeIf { it != tried.wtCity }?.let { city ->
            if (sendCity(s, city)) store.updatePending(id) { it.copy(wtCity = null) } else ok = false
        }
        sendWaitingZones(s)
        // Looked up now: they may have been called off meanwhile. The sync does not send these, so they were not tried yet.
        store.record(id)?.pending?.timers?.let { set ->
            _sendingTimers.update { it + 1 }
            try {
                if (!alreadyThere(s, set)) sendNow(s, set)
            } finally {
                _sendingTimers.update { it - 1 }
            }
        }
        sendWaitingSettings(s)
        if (!ok && model.alwaysConnected) link?.close()
    }

    /** After the watch's settings were closed: it kept no alarms until then, and its owner may have changed them there. */
    private suspend fun lookAtAlarms(s: SyncSession) {
        val waiting = store.record(id)?.pending ?: return
        if (waiting.alarms != null || waiting.wtCity != null) return applyEdits(s)
        try {
            val held = s.readAlarms().map { it.toDto() }
            store.updateSnapshot(id) { it.copy(alarms = held, alarmsAtMs = clock.millis()) }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            note("alarms: not read, ${e.message}")
        }
    }

    /**
     * Re-sends what drifts while a watch stays connected: zones if the phone's zone or daylight saving here or in
     * the world city changed, and the time. Does nothing for other models, or with auto sync off.
     */
    suspend fun refresh() {
        if (!model.alwaysConnected) return
        withContext(NonCancellable) {
            urgently {
                val s = live ?: return@urgently
                if (store.record(id)?.snapshot?.autoAdjust == false) return@urgently
                resend(s)
            }
        }
        readSteps(STEPS_FRESH_MS)
    }

    /** Changes whenever the watch needs its zones again. */
    private fun zones(at: Instant, wtCity: Int?): String =
        listOfNotNull(clock.zone, wtCity?.let(tables::zoneForCity)).joinToString { zoneStamp(at, it) }

    /** Sends the time, and the zones if they changed or with [zonesToo]. */
    private suspend fun resend(s: SyncSession, zonesToo: Boolean = false) {
        val zones = zones(clock.instant(), store.record(id)?.snapshot?.wtCity)
        if (succeeded(if (zones == sentZone && !zonesToo) s.syncTime() else s.syncZones())) {
            sentZone = zones
            store.updateSnapshot(id) { it.copy(lastSyncEpochMs = clock.millis(), lastResult = "synced", zones = s.zones ?: it.zones) }
        } else {
            link?.close() // reconnecting runs the full sequence
        }
    }

    /**
     * Collects the watch's steps if a session is open and the last read is at least [minAgeMs] old. Steps are
     * an extra: a failed read is noted and tried again next time, and never affects the connection.
     */
    suspend fun readSteps(minAgeMs: Long = 0) {
        if (steps == null || !model.countsSteps) return
        try {
            session.withLock {
                val link = link ?: return
                val age = steps.data.first().readAtMs?.let { clock.millis() - it }
                if (age != null && age in 0 until minAgeMs) return
                var result = ""
                val size = link.bulk {
                    transfer(CATEGORY_STEPS) {
                        val r = parseSteps(it, clock.instant())
                        steps.save(r, clock.instant(), clock.zone)
                        val confirm = r.unread == null
                        result = describe(r) + if (confirm) "" else ", not confirmed"
                        confirm
                    }
                }
                note("steps: $size bytes, saved: $result")
            }
            onSteps()
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            note("steps: not read, ${e.message}")
        }
    }

    /**
     * Collects what the watch noted about itself, unless that was done less than [minAgeMs] ago, and judges it. The watch empties
     * its log when told that it arrived, so it is stored before. An extra, like the steps. False if it failed. The caller holds
     * [session].
     */
    private suspend fun readStatus(link: WatchLink, minAgeMs: Long = 0, always: Boolean = false): Boolean {
        val store = status ?: return false
        val scale = model.battery ?: return false
        return try {
            val age = store.data.first().readAtMs?.let { clock.millis() - it }
            if (age != null && age in 0 until minAgeMs) return true
            var result = ""
            link.bulk(replies = false) {
                transfer(CATEGORY_STATUS, STATUS_LOG_SIZE) {
                    val at = clock.instant()
                    val log = parseStatusLog(it, at)
                    store.save(log, at)
                    result = "${log.slots.size} x 2 h, ${log.windows.size} x 8 h"
                    true
                }
            }
            note("status: saved, $result")
            store.check(clock.instant(), clock.zone, scale, always)
            true
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            note("status: not read, ${e.message}")
            false
        }
    }

    /** Has the watch judged now, by its latest notes. False if they could not be read. */
    suspend fun checkNow(): Boolean = withContext(NonCancellable) { urgently { link?.let { readStatus(it, always = true) } ?: false } }

    /** For the log: what a record held, without the counts themselves beyond the day's total. */
    private fun describe(r: StepRecord): String {
        val span = r.hours.keys.let { h ->
            if (h.isEmpty()) "" else " from ${Instant.ofEpochSecond(h.min() * 3600)} to ${Instant.ofEpochSecond(h.max() * 3600)}"
        }
        return "total ${r.total}, ${r.hours.size} hours$span" + (r.unread?.let { "; not understood: $it" } ?: "")
    }

    /** Re-sends the time while a session is open. False if there is none or it failed. */
    suspend fun syncNow(): Boolean = urgently { live?.let { succeeded(it.syncTime()) } ?: false }

    /**
     * Changes one alarm. True when the watch confirmed it; false when it was left pending. [change] may be applied
     * more than once, so it must set values rather than flip them.
     */
    suspend fun setAlarm(index: Int, change: (Alarm) -> Alarm): Boolean = edit(
        show = { s -> s.copy(alarms = s.alarms.mapIndexed { i, a -> if (i == index) change(a.toAlarm()).toDto() else a }) },
        apply = { s, shown -> store.record(id)?.pending.let { sendAlarms(s, shown.alarms, (it ?: PendingEdits()).alarmsChangedWith(index)) } },
        record = { p, shown, done ->
            if (done) p.copy(alarms = null, alarmsChanged = null) else p.copy(alarms = shown.alarms, alarmsChanged = p.alarmsChangedWith(index))
        },
    )

    private suspend fun sendAlarms(s: SyncSession, alarms: List<AlarmDto>, changed: Set<Int>?): Boolean =
        succeeded(s.applyAlarms(alarms.map { it.toAlarm() }, changed) { kept -> store.updateSnapshot(id) { it.copy(alarms = kept.map { a -> a.toDto() }, alarmsAtMs = clock.millis()) } })

    private val _sendingTimers = MutableStateFlow(0)

    /** How many sends are going out or waiting for their turn. */
    val sendingTimers: StateFlow<Int> = _sendingTimers

    /**
     * Puts [timers] on the watch now, or on the next connection. True once the watch was seen to hold them. If it
     * does not keep them they stay waiting, but the link is left alone: a countdown must not cost the connection.
     */
    suspend fun sendTimers(timers: TimerSet): Boolean = withContext(NonCancellable) {
        val set = if (model.timerSlots == 1) timers else timers.asSent()
        if (store.record(id) == null) return@withContext false
        _sendingTimers.update { it + 1 }
        try {
            store.updatePending(id) { it.copy(timers = set) }
            urgently {
                val record = store.record(id) ?: return@urgently false
                when {
                    // Another send came later, or a new connection was faster.
                    record.pending.timers != set -> record.pending.timers == null && record.snapshot.timers == set
                    else -> live?.let { sendNow(it, set) } ?: false
                }
            }
        } finally {
            _sendingTimers.update { it - 1 }
        }
    }

    /** Calls off a send that is still waiting. */
    suspend fun dropTimers() = store.updatePending(id) { it.copy(timers = null) }

    private suspend fun sendNow(s: SyncSession, set: TimerSet): Boolean = try {
        val held = s.writeTimers(set)
        settle(set, held)
        if (held != set) note("timers: not kept")
        held == set
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        note("timers: not sent, ${e.message}")
        e is WatchTimeout && alreadyThere(s, set) // it may have taken them, and only the answer got lost
    }

    /**
     * The link may have dropped after the watch took [set] but before we saw it. Writing it again would stop a
     * countdown started since.
     */
    private suspend fun alreadyThere(s: SyncSession, set: TimerSet): Boolean = try {
        val held = s.readTimers()
        settle(set, held)
        held == set
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        false
    }

    /** The watch holds [held]; if that is [set], it no longer waits. */
    private suspend fun settle(set: TimerSet, held: TimerSet) {
        store.updateSnapshot(id) { it.copy(timers = held) }
        if (held == set) store.updatePending(id) { p -> p.copy(timers = p.timers.takeIf { it != set }) }
    }

    /** How many messages of the phone the watch shows. */
    val messagesOn: Flow<Int> = store.messages(id).map(::countOn)

    /** How many are still to be cleared from it. */
    val messagesLeaving: Flow<Int> = store.messages(id).map { held -> held.count { it.place == Place.Leaving } }

    /** Takes all messages off the watch, now or on the next connection. The phone keeps them. */
    suspend fun clearMessages() {
        if (!model.showsMessages) return
        withContext(NonCancellable) {
            urgently { store.updateMessages(id, ::cleared) } // not while one is on its way
            messageLooks.trySend(Unit)
        }
    }

    /** The owner can change these with the buttons of the watch, which then tells all of them. */
    private suspend fun noticeMessageSettings(value: ByteArray) {
        val told = Setting.entries.filter { it.message.first() == Cls.READINESS }.associateWith { it.get(value.copyOfRange(1, value.size)) ?: return }
        store.takeSettings(id, told)
    }

    private val inRun: StateFlow<Boolean> get() = runs?.tracker?.underWay ?: MutableStateFlow(false)

    private suspend fun messagesWanted(): Boolean {
        if (takes.value == false || searching.value) return false
        val setting = store.record(id)?.let { it.pending.settings[Setting.MESSAGES] ?: it.snapshot.settings[Setting.MESSAGES] }
        return setting != 0 && !(setting == 2 && inRun.value)
    }

    /** How to write messages, asked ahead of time so that a call does not wait for it. Null if that is to be asked with the first. */
    private suspend fun messageForm(): Pair<TextLimits, Int>? = try {
        if (model.showsMessages && messagesWanted()) urgently { live?.messageForm() } else null
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        null
    }

    /** Keeps the watch's list like the phone's, for as long as the connection lasts. */
    private suspend fun deliverMessages(link: WatchLink, known: Pair<TextLimits, Int>?) {
        if (!model.showsMessages) return
        var form = known
        withTimeoutOrNull(MESSAGES_WAIT_MS) { takes.first { it != null } }
        coroutineScope {
            launch {
                val setting = store.watches.map { all -> all.find { it.id == id }?.run { pending.settings[Setting.MESSAGES] ?: snapshot.settings[Setting.MESSAGES] } }
                combine(phone, takes, setting.distinctUntilChanged(), inRun, searching) { _ -> }.collect { messageLooks.trySend(Unit) }
            }
            for (look in messageLooks) {
                try {
                    while (messagesWanted()) {
                        val more = urgently {
                            val step = nextStep(phone.value) ?: return@urgently false
                            val f = form ?: (live?.messageForm() ?: return@urgently false).also { form = it }
                            step(link, f.first, f.second)
                            true
                        }
                        if (!more) break
                    }
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    note("messages: not sent, ${e.message}")
                    delay(MESSAGES_RETRY_MS)
                    messageLooks.trySend(Unit)
                }
            }
        }
    }

    /** The one thing to do next: planned anew each time, as the phone's list changes meanwhile. Null if it is not known. */
    private suspend fun nextStep(now: List<PhoneMessage>?): (suspend (WatchLink, TextLimits, Int) -> Unit)? {
        val held = store.messages(id).first()
        val plan = if (now != null) plan(held, now) else MessagePlan(held.filter { it.place == Place.Leaving }, emptyList(), null, held)
        if (plan.known != held) store.updateMessages(id) { plan.known }
        plan.remove.firstOrNull()?.let { gone ->
            return { link, _, size ->
                write(link, encodeRemoval(gone.id), size)
                store.updateMessages(id) { removed(it, gone, now) }
                note("messages: one removed")
            }
        }
        val next = plan.show.firstOrNull() ?: return null
        return { link, limits, size ->
            // Never one the watch may still have from before the app was installed anew.
            val no = maxOf(lastMessage + 1, (held.maxOfOrNull { it.id } ?: 0) + 1, clock.instant().epochSecond.toInt())
            lastMessage = no
            store.updateMessages(id) { sending(it, next, no) }
            write(link, encodeMessage(no, next.message, popUp = next === plan.popUp, limits), size)
            store.updateMessages(id) { arrived(it, no) }
            note("messages: one shown")
        }
    }

    private suspend fun write(link: WatchLink, message: ByteArray, size: Int) = pieces(message, size).forEach {
        link.message(it)
        delay(MESSAGE_GAP_MS)
        if (!link.isConnected.value) throw IOException("connection lost")
    }

    /** Asks the watch for its timers, if it is connected. */
    suspend fun readTimers() {
        try {
            urgently {
                val held = live?.readTimers() ?: return@urgently
                store.updateSnapshot(id) { it.copy(timers = held) }
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            note("timers: not read, ${e.message}")
        }
    }

    private val _sendingTide = MutableStateFlow(0)

    /** How many sends are going out, waiting for their turn, or about to try again. */
    val sendingTide: StateFlow<Int> = _sendingTide

    private val _tideBusy = MutableStateFlow(false)

    /** The watch would not take a port just now; we are about to ask again. */
    val tideBusy: StateFlow<Boolean> = _tideBusy

    /**
     * Puts tide port [no] on the watch now, or on the next connection. True once the watch was seen to show it.
     * If it does not take it, it stays waiting; the link is left alone.
     */
    suspend fun sendTide(no: Int): Boolean = withContext(NonCancellable) {
        if (!model.showsTides || store.record(id) == null) return@withContext false
        store.updatePending(id) { it.copy(tide = no) }
        deliverTide()
        store.record(id)?.let { it.pending.tide == null && it.snapshot.tide == sent(no) } ?: false
    }

    /** Calls off a port that is still waiting. */
    suspend fun dropTide() = store.updatePending(id) { it.copy(tide = null) }

    /** Asks the watch which tide it shows, if it is connected. A port still waiting is tried again. */
    suspend fun readTide() {
        if (store.record(id)?.pending?.tide != null) return deliverTide()
        try {
            urgently {
                val held = live?.readTide() ?: return@urgently
                store.updateSnapshot(id) { it.copy(tide = held) }
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            note("tide: not read, ${e.message}")
        }
    }

    private fun sent(no: Int) = TideSetting(TideSetting.SENT_PORT, no)

    /** Sends the port that is waiting, if any. Asks a busy watch again for a while, leaving the connection free in between. */
    private suspend fun deliverTide() {
        if (!model.showsTides || store.record(id)?.pending?.tide == null) return
        _sendingTide.update { it + 1 }
        try {
            repeat(TIDE_ATTEMPTS) { n ->
                if (n > 0) delay(TIDE_RETRY_MS)
                _tideBusy.value = urgently { sendWaitingTide() }
                if (!_tideBusy.value) return
            }
        } finally {
            _tideBusy.value = false
            _sendingTide.update { it - 1 }
        }
    }

    /** One attempt at whichever port is waiting by now. True if the watch is busy, so that another may help. */
    private suspend fun sendWaitingTide(): Boolean {
        val s = live ?: return false
        val link = link ?: return false
        val no = store.record(id)?.pending?.tide ?: return false
        try {
            var held = s.readTide()
            if (held != sent(no)) {
                val record = tideRecord(no)
                if (record == null) {
                    note("tide: no port $no")
                    dropTide()
                    return false
                }
                link.bulk { sendTide(record) { _tideBusy.value = false } }
                if (store.record(id)?.pending?.tide != no) return false // called off or replaced meanwhile
                held = s.choosePort(no)
            }
            store.updateSnapshot(id) { it.copy(tide = held) }
            if (held == sent(no)) store.updatePending(id) { p -> p.copy(tide = p.tide.takeIf { it != no }) } else note("tide: not kept")
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            note("tide: not sent, ${e.message}")
            return e is TideRefused && e.worthAnotherTry
        }
        return false
    }

    private val _watchBusy = MutableStateFlow(false)

    /** The watch's own settings are open. It then takes changes without a word, but does not keep them. */
    val watchBusy: StateFlow<Boolean> = _watchBusy

    /** They were closed again. */
    private val settingsLeft = Channel<Unit>(Channel.CONFLATED)

    /** A setting or the profile did not get through; there may not be another connection for days. */
    private val settingsUnsent = Channel<Unit>(Channel.CONFLATED)

    /** The watch did not keep an alarm or a city because its settings were open. */
    @Volatile private var editsDue = false

    private suspend fun applyEdits(s: SyncSession) {
        editsDue = false
        applyPending(s, PendingEdits())
    }

    private suspend fun resendSettings() {
        var pause = SETTINGS_RETRY_MS
        for (again in settingsUnsent) {
            if (_watchBusy.value) {
                withTimeoutOrNull(SETTINGS_BUSY_MS) { _watchBusy.first { !it } }
                delay(AFTER_BUSY_MS)
            } else {
                delay(pause)
                pause = (pause * 2).coerceAtMost(MAX_RETRY_MS)
            }
            session.withLock {
                val s = live ?: return
                val sent = sendWaitingSettings(s)
                if (syncProfile(s) && sent) pause = SETTINGS_RETRY_MS
                if (editsDue) if (keepsNothing) settingsUnsent.trySend(Unit) else applyEdits(s)
            }
        }
    }

    private val _notKept = MutableStateFlow(emptySet<Setting>())

    /** Settings the watch would not take, until they are changed again. */
    val notKept: StateFlow<Set<Setting>> = _notKept

    /**
     * Changes a setting on the watch now, or on the next connection. Does nothing if its value is not known yet.
     * With [settleMs] it waits that long for another change of the same setting, and leaves the sending to that.
     */
    suspend fun changeSetting(setting: Setting, settleMs: Long = 0, change: (Int) -> Int) =
        changeSettings(listOf(setting), settleMs) { mapOf(setting to change(it.getValue(setting))) }

    /** The same for several [settings] that belong together. */
    suspend fun changeSettings(settings: List<Setting>, settleMs: Long = 0, change: (Map<Setting, Int>) -> Map<Setting, Int>) {
        if (!model.settings.containsAll(settings)) return
        withContext(NonCancellable) {
            val before = store.record(id) ?: return@withContext
            val known = settings.associateWith { before.pending.settings[it] ?: before.snapshot.settings[it] ?: return@withContext }
            var new = known
            store.chooseSettings(id) { waiting ->
                new = change(known + waiting.filterKeys { it in settings })
                new
            }
            _notKept.update { it - new.keys }
            if (settleMs > 0) {
                delay(settleMs)
                val waiting = store.record(id)?.pending?.settings.orEmpty()
                if (new.any { (setting, value) -> waiting[setting] != value }) return@withContext
            }
            urgently { live?.let { sendWaitingSettings(it) } }
        }
    }

    /** Asks the watch for [settings], if it is connected. Changes still waiting go out first. True if it told all of them. */
    suspend fun readSettings(settings: Collection<Setting>): Boolean {
        val ours = settings.filter { it in model.settings }
        if (ours.isEmpty()) return true
        urgently { live?.let { sendWaitingSettings(it) } }
        return ours.map { it.message }.distinct().map { message -> urgently { live?.let { takeSettings(it, message) } ?: false } }.all { it }
    }

    /** The owner has seen that these were [notKept]. */
    fun seenNotKept(settings: Collection<Setting>) = _notKept.update { it - settings.toSet() }

    /** Notices what was changed on the watch. Can wait for anything else. */
    private suspend fun lookAtSettings() {
        model.settings.map { it.message }.distinct().forEach { message -> session.withLock { live?.let { takeSettings(it, message) } } }
    }

    private suspend fun takeSettings(s: SyncSession, message: List<Int>): Boolean = try {
        store.takeSettings(id, s.readSettings(message))
        true
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        note("settings: not read, ${e.message}")
        false
    }

    /** True if [block] went through. If not, it is noted, and tried again later where that may help. */
    private suspend fun retried(block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        note("settings: not sent, ${e.message}")
        if (e !is NotUnderstood && e !is WatchError) settingsUnsent.trySend(Unit)
        false
    }

    /** Those the watch does not take are given up, so that the app shows what it has. The rest waits on. */
    private suspend fun sendWaitingSettings(s: SyncSession): Boolean {
        val wasBusy = keepsNothing
        return retried {
            val waiting = store.record(id)?.pending?.settings.orEmpty()
            // The unit first: a goal for the month is a number of km or miles, whichever the watch has by then.
            for (message in waiting.keys.sortedBy { it != Setting.MILES }.map { it.message }.distinct()) {
                val wanted = waiting.filterKeys { it.message == message }
                val held = try {
                    s.changeSettings(message, wanted)
                } catch (e: WatchError) { // it could not be read, so we cannot tell; waits for the next connection
                    note("settings: no answer, ${e.message}")
                    continue
                }
                val missed = wanted.filter { (setting, value) -> held[setting] != value }.keys
                store.takeSettings(id, held)
                if (missed.isNotEmpty() && (wasBusy || keepsNothing)) {
                    settingsUnsent.trySend(Unit)
                    continue
                }
                _notKept.update { it - wanted.keys + missed } // first, or it looks kept for a moment
                store.updatePending(id) { p -> p.copy(settings = p.settings.filterNot { (setting, value) -> wanted[setting] == value }) }
                if (missed.isNotEmpty()) note("settings: not kept, $missed")
            }
        }
    }

    private val _profileNotKept = MutableStateFlow(false)

    /** The watch would not take the wearer's profile. */
    val profileNotKept: StateFlow<Boolean> = _profileNotKept

    /** Gives the watch the app's profile, and takes over what was changed on the watch, if it is connected. */
    suspend fun syncProfile() {
        if (model.hasProfile) urgently { live?.let { syncProfile(it) } }
    }

    private suspend fun syncProfile(s: SyncSession): Boolean {
        val wasBusy = keepsNothing
        return retried {
            val reply = s.changeProfile { held -> store.mergePerson(id, held) ?: held }
            store.updateSnapshot(id) { it.copy(profile = reply.held, profileSent = null, unitsDue = it.unitsDue.takeUnless { reply.kept }) }
            val waits = !reply.kept && (wasBusy || keepsNothing)
            if (waits) settingsUnsent.trySend(Unit)
            _profileNotKept.value = !reply.kept && !waits
            if (!reply.kept) note("profile: not kept")
        }
    }

    /**
     * Changes the units kept with the profile, on the watch, now. True if it kept them; null if it is not connected
     * or gave no usable answer. A watch without a profile is left alone.
     */
    suspend fun changeUnits(change: (Profile) -> Profile): Boolean? {
        if (!model.hasProfile) return null
        return withContext(NonCancellable) {
            try {
                urgently {
                    val s = live ?: return@urgently null
                    val reply = s.changeProfile { if (it.given) change(it) else it }
                    if (reply.kept) store.chooseUnits(id, reply.held.units)
                    syncProfile(s) // the app knows the values exactly
                    reply.kept
                }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                note("units: no answer, ${e.message}")
                null
            }
        }
    }

    private val _sendingCity = MutableStateFlow(0)

    /** How many world cities are going out or waiting for their turn. */
    val sendingCity: StateFlow<Int> = _sendingCity

    suspend fun setWtCity(cityNo: Int) {
        _sendingCity.update { it + 1 }
        try {
            edit(
                show = { it.copy(wtCity = cityNo) },
                apply = { s, _ -> sendCity(s, cityNo) },
                // Summer time by hand was meant for the city before.
                record = { p, _, done -> p.copy(wtCity = if (done) null else cityNo, zones = p.zones.copy(worldSummer = null)) },
            )
        } finally {
            _sendingCity.update { it - 1 }
        }
    }

    private suspend fun sendCity(s: SyncSession, city: Int): Boolean {
        val done = succeeded(s.applyWtCity(city))
        if (done) store.updateSnapshot(id) { it.copy(wtCity = city, zones = s.zones ?: it.zones) }
        return done
    }

    /** Changes the summer time and the dials, now or on the next connection. What [edits] leaves open stays as chosen before. */
    suspend fun changeZones(edits: ZoneEdits) {
        val swap = edits.worldOnMain?.takeIf { model.hasTwoDials }
        withContext(NonCancellable) {
            store.updatePending(id) {
                val z = it.zones
                it.copy(zones = ZoneEdits(swap ?: z.worldOnMain, edits.homeSummer ?: z.homeSummer, edits.worldSummer ?: z.worldSummer))
            }
            urgently { live?.let { sendWaitingZones(it) } }
        }
    }

    /** Summer time first: it is told by dial, and a swap moves it with its city. */
    private suspend fun sendWaitingZones(s: SyncSession) {
        val z = store.record(id)?.pending?.zones ?: return
        listOf(ZoneEdits(homeSummer = z.homeSummer), ZoneEdits(worldSummer = z.worldSummer), ZoneEdits(worldOnMain = z.worldOnMain)).forEach {
            if (!sendZones(s, it)) return
        }
    }

    /** Hands of the watch do not show the time, but wait for [adjust]. Guarded by [session]. */
    private var handsOut = false
    private val adjusting = Mutex()

    /**
     * Turns [hand] to where it should point, then moves it by each of [moves], in steps, until this is cancelled. The hands go
     * back to the time at the end, or with the next connection if this one is lost. The main dial needs no moves.
     */
    suspend fun adjust(hand: Hand, moves: ReceiveChannel<Int>, tell: (HandStep) -> Unit) = adjusting.withLock {
        var s: SyncSession? = null
        try {
            tell(HandStep.Moving)
            val found = whole {
                val now = live ?: throw IOException("not connected")
                store.updateSnapshot(id) { it.copy(handsOut = true) } // first, or nobody would know
                handsOut = true
                s = now
                now.takeHand(hand)
            }
            if (hand == Hand.Home) return@withLock tell(if (found) HandStep.Found else HandStep.NotFound)
            tell(HandStep.Ready)
            for (first in moves) {
                var by = first
                while (true) by += moves.tryReceive().getOrNull() ?: break // tapped while it moved
                if (by == 0) continue // the watch may have nothing to say about that
                tell(HandStep.Moving)
                whole {
                    if (!handsOut || live !== s) throw IOException("the hands are back already")
                    s!!.moveHand(hand, by)
                }
                tell(HandStep.Ready)
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            note("hands: ${e.message ?: e.javaClass.simpleName}")
            tell(HandStep.Lost)
        } finally {
            whole { s?.let { putBack(it) } }
        }
    }

    /** A hand that is on its way gets there and the watch takes that for its place, also if the page is closed meanwhile. */
    private suspend fun <T> whole(block: suspend () -> T): T = withContext(NonCancellable) { session.withLock { block() } }

    /** Unless that is done, or the connection of [s] is gone. The caller holds [session]. */
    private suspend fun putBack(s: SyncSession) {
        if (!handsOut || live !== s) return
        handsOut = false
        putHandsBack(s)
    }

    private suspend fun putHandsBack(s: SyncSession) {
        val failure = s.leaveHands()
        // Without a connection the watch puts them back by itself, and then refuses to do it again.
        val done = failure == null || failure.cause is WatchError
        note("hands: ${if (failure == null) "back" else if (done) "back already" else "not back, ${failure.cause}"}")
        if (done) store.updateSnapshot(id) { it.copy(handsOut = false) }
    }

    /** Sends the one thing in [edit], if any, unless the watch has it already. */
    private suspend fun sendZones(s: SyncSession, edit: ZoneEdits): Boolean {
        val held = s.zones ?: return false
        val there = listOf(edit.worldOnMain to held.worldOnMain, edit.homeSummer to held.homeSummer, edit.worldSummer to held.worldSummer)
            .all { (wanted, now) -> wanted == null || wanted == now }
        if (!there && !succeeded(s.applyZones(edit))) return false
        store.updateSnapshot(id) { it.copy(zones = s.zones) }
        store.updatePending(id) { p ->
            fun <T> left(waiting: T?, sent: T?) = waiting.takeIf { it != sent }
            val z = p.zones
            p.copy(zones = ZoneEdits(left(z.worldOnMain, edit.worldOnMain), left(z.homeSummer, edit.homeSummer), left(z.worldSummer, edit.worldSummer)))
        }
        return true
    }

    /** On an always-connected watch this only controls [refresh]; there is nothing to send. */
    suspend fun setAutoAdjust(enabled: Boolean) {
        if (model.alwaysConnected) {
            store.updateSnapshot(id) { it.copy(autoAdjust = enabled) }
            return
        }
        edit(
            show = { it.copy(autoAdjust = enabled) },
            apply = { s, _ -> succeeded(s.applyAutoAdjust(enabled)) },
            record = { p, _, done -> p.copy(autoAdjust = if (done) null else enabled) },
        )
    }

    /**
     * Applies an edit on the open session, or leaves it pending. Finishes even when the screen that started
     * it goes away (e.g. the city picker closing right after a pick).
     */
    private suspend fun edit(
        show: (WatchSnapshot) -> WatchSnapshot,
        apply: suspend (SyncSession, WatchSnapshot) -> Boolean,
        record: (PendingEdits, WatchSnapshot, Boolean) -> PendingEdits,
    ): Boolean = withContext(NonCancellable) {
        if (store.record(id) == null) return@withContext false
        store.updateSnapshot(id, show)
        urgently {
            store.updateSnapshot(id, show) // again: a sync finishing in between may have replaced it
            val shown = store.record(id)?.snapshot ?: return@urgently false
            val s = live
            val wasBusy = keepsNothing
            val done = s != null && apply(s, shown)
            store.updatePending(id) { record(it, shown, done) }
            if (s != null && !done && model.alwaysConnected) {
                if (wasBusy || keepsNothing) {
                    editsDue = true
                    settingsUnsent.trySend(Unit)
                } else {
                    link?.close() // a permanent link gives no "next connection" to wait for, so make one
                }
            }
            done
        }
    }

    private fun succeeded(failure: SessionResult.Failed?): Boolean {
        failure?.let { note("live edit failed at ${it.step}: ${it.cause}") }
        return failure == null
    }

    private suspend fun log(reason: Int, result: String) {
        note("session: reason=$reason $result")
        store.appendLog(id, SyncLogEntry(clock.millis(), reason, result))
    }
}
