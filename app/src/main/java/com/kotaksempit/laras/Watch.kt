package com.kotaksempit.laras

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.companion.AssociationInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.kotaksempit.laras.ble.GattWatchLink
import com.kotaksempit.laras.ble.PacketLog
import com.kotaksempit.laras.data.PendingEdits
import com.kotaksempit.laras.data.PictureFetches
import com.kotaksempit.laras.data.Preset
import com.kotaksempit.laras.data.PresetStore
import com.kotaksempit.laras.data.Presets
import com.kotaksempit.laras.data.RunStore
import com.kotaksempit.laras.data.StatusData
import com.kotaksempit.laras.data.StatusStore
import com.kotaksempit.laras.data.StepData
import com.kotaksempit.laras.data.StepStore
import com.kotaksempit.laras.data.SyncLogEntry
import com.kotaksempit.laras.data.WatchId
import com.kotaksempit.laras.data.WatchPictures
import com.kotaksempit.laras.data.WatchRecord
import com.kotaksempit.laras.data.WatchSnapshot
import com.kotaksempit.laras.data.WatchStore
import com.kotaksempit.laras.data.orWhileUnreadable
import com.kotaksempit.laras.data.presetStore
import com.kotaksempit.laras.data.runStore
import com.kotaksempit.laras.data.statusStore
import com.kotaksempit.laras.data.stepStore
import com.kotaksempit.laras.data.watchStore
import com.kotaksempit.laras.health.HealthConnectRuns
import com.kotaksempit.laras.health.HealthConnectSink
import com.kotaksempit.laras.health.RunExporter
import com.kotaksempit.laras.health.StepExporter
import com.kotaksempit.laras.protocol.BodyUnits
import com.kotaksempit.laras.protocol.Person
import com.kotaksempit.laras.protocol.Profile
import com.kotaksempit.laras.protocol.Setting
import com.kotaksempit.laras.protocol.WatchModel
import com.kotaksempit.laras.protocol.edited
import com.kotaksempit.laras.protocol.encodeTideRecord
import com.kotaksempit.laras.protocol.on
import com.kotaksempit.laras.protocol.personOf
import com.kotaksempit.laras.service.FallbackSyncService
import com.kotaksempit.laras.service.AndroidPairing
import com.kotaksempit.laras.service.Paired
import com.kotaksempit.laras.service.Pairing
import com.kotaksempit.laras.service.PhoneFinder
import com.kotaksempit.laras.service.PhonePositions
import com.kotaksempit.laras.service.mayFollowPhone
import com.kotaksempit.laras.sync.RunTracker
import com.kotaksempit.laras.sync.SharedPositions
import com.kotaksempit.laras.sync.Runs
import com.kotaksempit.laras.sync.STEPS_FRESH_MS
import com.kotaksempit.laras.sync.PhoneMessage
import com.kotaksempit.laras.sync.Posted
import com.kotaksempit.laras.sync.messagesFor
import com.kotaksempit.laras.sync.sendersIn
import com.kotaksempit.laras.sync.MessageRules
import kotlinx.coroutines.flow.filterNotNull
import com.kotaksempit.laras.sync.WatchRunner
import com.kotaksempit.laras.tide.Ports
import com.kotaksempit.laras.zone.CityTables
import com.kotaksempit.laras.zone.nextRefresh
import com.kotaksempit.laras.update.PhoneUpdates
import com.kotaksempit.laras.update.Updates
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** One paired watch, as shown on screen. */
data class WatchUiState(
    val id: WatchId,
    val name: String = id.model.displayName,
    val connected: Boolean = false,
    val snapshot: WatchSnapshot = WatchSnapshot(),
    val pending: PendingEdits = PendingEdits(),
    val log: List<SyncLogEntry> = emptyList(),
) {
    val model get() = id.model
}

data class AppState(
    /** False until storage has been read. */
    val loaded: Boolean = false,
    val watches: List<WatchUiState> = emptyList(),
    val selected: WatchUiState? = null,
    /** The first thing to see. */
    val welcomeDue: Boolean = false,
    /** The watch just paired, for which to ask the owner about themselves. */
    val aboutDue: WatchUiState? = null,
)

private data class Stored(val records: List<WatchRecord>, val selected: WatchId?, val welcomeDue: Boolean, val about: WatchId?)

sealed interface PairingNews {
    data object Connecting : PairingNews
    data object NotSaved : PairingNews
    data class Done(val paired: Paired) : PairingNews
}

/** The phone's clock; reads the time zone afresh on every call, unlike `Clock.systemDefaultZone()`. */
private object PhoneClock : Clock() {
    override fun instant(): Instant = Instant.now()
    override fun getZone(): ZoneId = ZoneId.systemDefault()
    override fun withZone(zone: ZoneId): Clock = system(zone)
}

/**
 * Process-wide entry point: one [WatchRunner] per watch, plus the system events that concern them. What belongs to a watch
 * is made when first asked for, and stays when the watch is forgotten: it may come back, and there must never be two.
 */
@SuppressLint("MissingPermission")
@OptIn(ExperimentalCoroutinesApi::class)
object Watch {
    private const val REFRESH_WINDOW_MS = 15 * 60_000L
    private const val PATH_KEPT_S = 7 * 86_400L

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var tables: CityTables
        private set
    private lateinit var app: Context
    private lateinit var store: WatchStore
    private lateinit var presetStore: PresetStore
    private lateinit var exporter: StepExporter
    private lateinit var runExporter: RunExporter
    private lateinit var positions: SharedPositions
    private lateinit var pairing: Pairing
    private lateinit var adapter: BluetoothAdapter
    lateinit var pictures: WatchPictures
        private set
    /** Null in Laras Dev: a release cannot take its place. */
    var updates: Updates? = null
        private set

    private val runners = ConcurrentHashMap<WatchId, WatchRunner>()
    private val trackers = ConcurrentHashMap<WatchId, RunTracker>()
    private val stepStores = ConcurrentHashMap<WatchId, StepStore>()
    private val statusStores = ConcurrentHashMap<WatchId, StatusStore>()
    private val runStores = ConcurrentHashMap<WatchId, RunStore>()

    /** Any that can: the switches are the same for all watches. */
    private val stepSwitch get() = steps(WatchId(WatchModel.entries.first { it.countsSteps }))
    private val runSwitch get() = runs(WatchId(WatchModel.entries.first { it.recordsRuns }))

    private val _state = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = _state
    private val uiVisible = MutableStateFlow(false)

    @Synchronized
    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        tables = app.assets.let {
            CityTables.parse(
                it.open("casio/dst_city_ht.txt").reader().readText(),
                it.open("casio/dst_city_wt.txt").reader().readText(),
            )
        }
        store = app.watchStore()
        presetStore = app.presetStore()
        exporter = StepExporter({ known { it.countsSteps }.map(::steps) }, HealthConnectSink(app), PhoneClock) { PacketLog.note(it) }
        pictures = WatchPictures(File(app.filesDir, "pictures"), File(app.cacheDir, "previews"))
        pictureFetches = PictureFetches(CoroutineScope(scope.coroutineContext + Dispatchers.IO), pictures)
        runExporter = RunExporter({ known { it.recordsRuns }.associateWith(::runs) }, HealthConnectRuns(app), PhoneClock) { PacketLog.note(it) }
        positions = SharedPositions(PhonePositions(app))
        if (!BuildConfig.DEBUG) {
            val phone = PhoneUpdates(app, { trackers.values.any { it.isFollowing } }, uiVisible::value)
            updates = Updates(BuildConfig.VERSION_CODE, phone, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), System::currentTimeMillis)
            scope.launch(Dispatchers.IO) { phone.clean() } // the one this was installed from
        }
        pairing = Pairing(store, AndroidPairing(app), ::end) { id ->
            startLoops()
            runner(id).appeared()
        }
        runBlocking { store.migrate() } // before anything can read the store
        adapter = app.getSystemService(BluetoothManager::class.java).adapter
        combine(store.watches, store.selected, store.welcomeDue, store.aboutDue, ::Stored).flatMapLatest { (records, selected, welcomeDue, about) ->
            val connected = if (records.isEmpty()) flowOf(emptyList()) else combine(records.map { runner(it.id).connected }) { it.toList() }
            connected.map { up ->
                val watches = records.mapIndexed { i, r -> WatchUiState(r.id, r.name, up[i], r.snapshot, r.pending, r.log) }
                AppState(
                    true, watches, selected = watches.firstOrNull { it.id == selected } ?: watches.firstOrNull(),
                    welcomeDue, aboutDue = watches.firstOrNull { it.id == about },
                )
            }
        }.onEach { _state.value = it }.launchIn(scope)
        state.map { worldZones() }.distinctUntilChanged().onEach { armRefresh() }.launchIn(scope)
        combine(store.fallbackMode, store.watches) { on, all -> on && all.isNotEmpty() }
            .distinctUntilChanged()
            .onEach { run -> FallbackSyncService.setRunning(app, run) }
            .launchIn(scope)
        combine(store.watches.map { all -> all.map { it.id } }.distinctUntilChanged(), uiVisible) { ids, visible -> if (visible) ids else emptyList() }
            .onEach { ids -> withContext(Dispatchers.IO) { ids.forEach(pictureFetches::chooseFirst) } }
            .launchIn(scope)
        combine(posted, store.messageRules) { all, rules -> all?.let { messagesFor(it, rules, PhoneClock.zone) } }
            .onEach { now ->
                if (now?.size != phoneMessages.value?.size) PacketLog.note("notifications: ${now?.size ?: "unknown"} for the watch")
                phoneMessages.value = now
            }
            .launchIn(scope)
        scope.launch { posted.filterNotNull().collect { all -> runCatching { store.addSenders(sendersIn(all)) } } }
        PhoneFinder.restoreVolume(app)
        listenToSystem()
        scope.launch { known { it.recordsRuns }.forEach { tracker(it).restore(runner(it)::tell) } }
        scope.launch { startLoops() }
    }

    /** For what the owner does on a page: goes on when that is left, and storage that fails does not end the app. */
    fun act(block: suspend CoroutineScope.() -> Unit): Job = scope.launch(storageFailed, block = block)

    private val storageFailed = CoroutineExceptionHandler { _, e ->
        if (e is IOException) {
            PacketLog.note("storage: not saved, ${e.javaClass.simpleName}")
        } else {
            Thread.getDefaultUncaughtExceptionHandler()?.uncaughtException(Thread.currentThread(), e)
        }
    }

    /** Paths whose run the watch no longer has. A week, in case its clock was off or it was not reached. */
    private suspend fun dropOldPaths(id: WatchId) {
        if (!tracker(id).underWay.value) runs(id).dropPathsWithoutRun(before = PhoneClock.instant().epochSecond - PATH_KEPT_S)
    }

    /** Edits and "sync now" for one watch. */
    fun runner(id: WatchId): WatchRunner = runners.computeIfAbsent(id) {
        WatchRunner(
            id, scope, store, tables, PhoneClock, uiVisible, { PacketLog.note(it, id.tag) },
            steps(id), onSteps = { scope.launch { exporter.push(); runExporter.push() } },
            runs = if (!id.model.recordsRuns) null else runs(id).let { store ->
                Runs(tracker(id), store::has, store::save, onRead = { dropOldPaths(id) }, onNew = { scope.launch { runExporter.push() } })
            },
            tideRecord = ::tideRecord,
            find = { on -> if (on) PhoneFinder.ring(app) else PhoneFinder.stop() },
            phone = phoneMessages,
            status = if (id.model.enoughLight == null) null else status(id),
        ) { address -> GattWatchLink(app, adapter.getRemoteDevice(address), id.tag) }
    }

    private fun tracker(id: WatchId): RunTracker = trackers.computeIfAbsent(id) {
        RunTracker(
            scope, System::currentTimeMillis, positions.forOneWatch(), ::mayFollow, runs(id)::openPath,
            File(app.filesDir, if (id.n == 1) "current-run.json" else "current-run-${id.key}.json"),
        ) { PacketLog.note(it, id.tag) }
    }

    /** Everything this watch has counted. */
    private fun steps(id: WatchId): StepStore = stepStores.computeIfAbsent(id) { app.stepStore(it) }

    /** What this watch noted about itself. */
    private fun status(id: WatchId): StatusStore = statusStores.computeIfAbsent(id) { app.statusStore(it) }

    /** The runs of this watch, with their paths. */
    fun runs(id: WatchId): RunStore = runStores.computeIfAbsent(id) { app.runStore(it) }

    /** The watches of which there may be data, also forgotten ones. */
    private suspend fun known(which: (WatchModel) -> Boolean) = store.known.first().filter { which(it.model) }

    lateinit var pictureFetches: PictureFetches
        private set

    val fallbackMode get() = store.fallbackMode
    val gray get() = store.gray
    val runScreen get() = store.runScreen

    suspend fun setGray(on: Boolean) = store.setGray(on)

    suspend fun setRunScreen(n: Int) = store.setRunScreen(n)

    fun setUiVisible(visible: Boolean) {
        uiVisible.value = visible
        if (visible) {
            PhoneFinder.stop() // found
            PhoneFinder.restoreVolume(app)
        }
        if (visible) runners.values.filter { it.model.alwaysConnected }.forEach { it.wake() }
        if (visible) readSteps()
    }

    /** Everything the watch has counted; empty while the file cannot be read. */
    fun stepData(id: WatchId): Flow<StepData> = steps(id).data.orWhileUnreadable(StepData())

    /** What the watch noted about itself; empty while the file cannot be read. */
    fun statusData(id: WatchId): Flow<StatusData> = status(id).data.orWhileUnreadable(StatusData())

    val stepsToHealth: Flow<Boolean> get() = stepSwitch.data.orWhileUnreadable(StepData()).map { it.health }
    val runsToHealth: Flow<Boolean> get() = runSwitch.health
    val recordPath: Flow<Boolean> get() = runSwitch.recordPath

    /** The owner's timer presets; empty while the file cannot be read. */
    val presets: Flow<Presets> get() = presetStore.presets.orWhileUnreadable(Presets())

    /** The wearer, for all watches; null until a watch or the owner has told. */
    val person: Flow<Person?> get() = store.person.orWhileUnreadable(null)

    /** Applies [change] to the wearer's profile, shown in the units of [units]. Connected watches get it at once. */
    suspend fun changePerson(units: Profile, change: (Profile) -> Profile): Profile = withContext(NonCancellable) {
        var shown = units
        store.updatePerson { p ->
            val now = p?.on(units) ?: units
            shown = change(now)
            p?.edited(now, shown) ?: personOf(shown)
        }
        shown
    }

    suspend fun welcomed() = store.welcomed()

    /** What the owner answered after pairing [id]: goes there now, and to every watch paired later. */
    suspend fun tell(id: WatchId, units: BodyUnits?, settings: Map<Setting, Int>, person: (Person?) -> Person) {
        store.tell(id, units, settings, person)
        runner(id).syncProfile()
        if (settings.isNotEmpty()) runner(id).readSettings(settings.keys) // sends them first
    }

    suspend fun askedAbout() = store.askedAbout()

    suspend fun savePreset(p: Preset) = presetStore.save(p)

    suspend fun deletePreset(id: String) = presetStore.delete(id)

    /** Puts [p] on the watch, or leaves it waiting for the next connection. */
    suspend fun sendPreset(id: WatchId, p: Preset) {
        presetStore.sent(id, p)
        runner(id).sendTimers(p.set)
    }

    private val portList = scope.async(Dispatchers.IO, CoroutineStart.LAZY) {
        Ports.parse(app.assets.open("tides/ports.txt").reader().use { it.readText() })
    }

    /** Every tide port the app knows. Takes a moment the first time. */
    suspend fun ports(): Ports = portList.await()

    private suspend fun tideRecord(no: Int): ByteArray? {
        val port = ports().find(no) ?: return null
        return tables.clockFor(ZoneId.of(port.zone), PhoneClock.instant())?.let { encodeTideRecord(port, it) }
    }

    /** What also goes to Health Connect. Turning something on sends its last 30 days at once. */
    suspend fun setHealth(steps: Boolean, runs: Boolean) {
        stepSwitch.setHealth(steps)
        runSwitch.setHealth(runs)
        exporter.push()
        runExporter.push()
    }

    /** Asks for new steps, unless the last ones are recent. */
    fun readSteps() {
        scope.launch { runners.values.forEach { launch { it.readSteps(STEPS_FRESH_MS) } } }
    }

    /** Whether the phone's path is wanted and allowed. A permission taken away turns the switch off. */
    private suspend fun mayFollow(): Boolean {
        if (!recordPath.first()) return false
        if (mayFollowPhone(app)) return true
        runSwitch.setRecordPath(false)
        PacketLog.note("run: location no longer allowed, turned off")
        return false
    }

    suspend fun setRecordPath(on: Boolean) {
        runSwitch.setRecordPath(on)
        if (!on) trackers.values.forEach { it.stopFollowing() }
    }

    suspend fun deleteSteps(id: WatchId, day: LocalDate, zone: ZoneId) {
        try {
            steps(id).delete(day, zone)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            PacketLog.note("steps: not deleted, ${e.javaClass.simpleName}")
        }
    }

    suspend fun setWalk(id: WatchId, start: Long, walk: Boolean) {
        runs(id).setWalk(start, walk)
        runExporter.push()
    }

    /** Stops following the phone; the watch goes on with the run. One that is not followed may be later. */
    fun stopFollowing() {
        scope.launch { trackers.values.filter { it.isFollowing }.forEach { it.stopFollowing() } }
    }

    suspend fun select(id: WatchId) = store.select(id)

    suspend fun rename(id: WatchId, name: String) = store.rename(id, name)

    private val posted = MutableStateFlow<List<Posted>?>(null)

    /** The notifications of the phone that go to the watches; null while we cannot see them. */
    private val phoneMessages = MutableStateFlow<List<PhoneMessage>?>(null)

    /** Which notifications go to the watches. */
    val messageRules: Flow<MessageRules> get() = store.messageRules

    suspend fun setMessageRules(change: (MessageRules) -> MessageRules) = store.updateMessageRules(change)

    /** The apps that sent something lately, and when. */
    val senders: Flow<Map<String, Long>> get() = store.senders

    /** All the phone shows now; null once we can no longer see them. */
    fun phoneShows(all: List<Posted>?) {
        posted.value = all
    }

    /** Called when the system reports a device nearby. */
    fun onAppeared(address: String) {
        scope.launch {
            store.watches.first().firstOrNull { it.address.equals(address, ignoreCase = true) }
                ?.let { runner(it.id).appeared() }
        }
    }

    /** "Reliable" mode: hold a waiting connection for every watch, kept alive by a foreground service. */
    suspend fun setFallbackMode(on: Boolean) {
        store.setFallbackMode(on)
        if (on) startLoops() else runners.values.filter { !it.model.alwaysConnected }.forEach { it.stop() }
    }

    private suspend fun startLoops() {
        val reliable = store.fallbackMode.first()
        store.watches.first().filter { reliable || it.model.alwaysConnected }.forEach { runner(it.id).startLoop() }
    }

    /** Android has registered a watch: adds it and selects it. [model] is what its name says, if it could be read. */
    fun paired(info: AssociationInfo, model: WatchModel?) {
        val address = info.deviceMacAddress?.toString()?.uppercase()
        _pairingNews.value = PairingNews.Connecting
        scope.launch {
            _pairingNews.value = try {
                PacketLog.note("associated $address id=${info.id}")
                PairingNews.Done(if (address == null) Paired.NoModel else pairing.paired(info.id, address, model))
            } catch (e: IOException) {
                PacketLog.note("storage: watch not saved, ${e.javaClass.simpleName}")
                PairingNews.NotSaved
            }
        }
    }

    private val _pairingNews = MutableStateFlow<PairingNews?>(null)

    /** How it goes with adding a watch. Kept here, as the page can be made anew meanwhile, e.g. when the phone is unfolded. */
    val pairingNews: StateFlow<PairingNews?> = _pairingNews

    fun seenPairingNews() {
        _pairingNews.update { it as? PairingNews.Connecting }
    }

    /** The record goes first: without one, nothing the system reports meanwhile can begin a connection. */
    private suspend fun end(id: WatchId) {
        store.clearWatch(id)
        runner(id).stop(atOnce = true)
        store.clearWatch(id) // what was still being written
        if (id.model.recordsRuns) tracker(id).cancel()
    }

    suspend fun forget(id: WatchId) {
        seenPairingNews() // it may name this watch
        pairing.forget(id)
    }

    private fun listenToSystem() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    BluetoothAdapter.ACTION_STATE_CHANGED ->
                        when (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                            BluetoothAdapter.STATE_OFF -> runners.values.forEach { it.linkLost() }
                            BluetoothAdapter.STATE_ON -> runners.values.forEach { it.bluetoothOn() }
                        }
                    else -> refreshAll()
                }
            }
        }
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
    }

    private fun refreshAll() {
        scope.launch { runners.values.forEach { launch { it.refresh() } } }
        armRefresh()
    }

    private fun worldZones(): List<ZoneId> = state.value.watches.mapNotNull { w -> w.snapshot.wtCity?.let(tables::zoneForCity) }

    private val refreshAlarm = AlarmManager.OnAlarmListener { refreshAll() }

    /** Sets (or moves) the next periodic refresh. Lives and dies with the process, like the connections it serves. */
    private fun armRefresh() {
        val now = PhoneClock.instant()
        val wait = Duration.between(now, nextRefresh(now, PhoneClock.zone, worldZones())).toMillis()
        app.getSystemService(AlarmManager::class.java).setWindow(
            AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + wait, REFRESH_WINDOW_MS,
            "refresh", refreshAlarm, Handler(Looper.getMainLooper()),
        )
    }
}
