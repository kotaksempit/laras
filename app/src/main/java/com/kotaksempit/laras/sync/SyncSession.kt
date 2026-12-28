package com.kotaksempit.laras.sync

import com.kotaksempit.laras.data.PendingEdits
import com.kotaksempit.laras.protocol.Alarm
import com.kotaksempit.laras.protocol.CHANGE_MESSAGES
import com.kotaksempit.laras.protocol.CHANGE_SCRIPT
import com.kotaksempit.laras.protocol.Cls
import com.kotaksempit.laras.protocol.CLOSE_HANDS
import com.kotaksempit.laras.protocol.FIND_HANDS
import com.kotaksempit.laras.protocol.Hand
import com.kotaksempit.laras.protocol.LEAVE_HAND
import com.kotaksempit.laras.protocol.OPEN_HANDS
import com.kotaksempit.laras.protocol.found
import com.kotaksempit.laras.protocol.handIsRight
import com.kotaksempit.laras.protocol.pickHand
import com.kotaksempit.laras.protocol.turnHand
import com.kotaksempit.laras.protocol.MESSAGE_SETTINGS
import com.kotaksempit.laras.protocol.TextLimits
import com.kotaksempit.laras.protocol.pieceSize
import com.kotaksempit.laras.protocol.textLimits
import com.kotaksempit.laras.protocol.DstWatchState
import com.kotaksempit.laras.protocol.Reason
import com.kotaksempit.laras.protocol.Sble
import com.kotaksempit.laras.protocol.TIDE_SETTING
import com.kotaksempit.laras.protocol.TideSetting
import com.kotaksempit.laras.protocol.TimerSet
import com.kotaksempit.laras.protocol.WatchModel
import com.kotaksempit.laras.protocol.WatchTimer
import com.kotaksempit.laras.protocol.ZoneEdits
import com.kotaksempit.laras.protocol.Zones
import com.kotaksempit.laras.protocol.appInfoMatches
import com.kotaksempit.laras.protocol.connectionReason
import com.kotaksempit.laras.protocol.decodeProfile
import com.kotaksempit.laras.protocol.encodeProfile
import com.kotaksempit.laras.protocol.Profile
import com.kotaksempit.laras.protocol.Setting
import com.kotaksempit.laras.protocol.decodeAlarms
import com.kotaksempit.laras.protocol.decodePlainTimer
import com.kotaksempit.laras.protocol.decodeTideSetting
import com.kotaksempit.laras.protocol.decodeTimers
import com.kotaksempit.laras.protocol.encodeAlarms
import com.kotaksempit.laras.protocol.encodeAppInfo
import com.kotaksempit.laras.protocol.encodeCurrentTime
import com.kotaksempit.laras.protocol.encodePlainTimer
import com.kotaksempit.laras.protocol.encodeTideSetting
import com.kotaksempit.laras.protocol.encodeTimerNames
import com.kotaksempit.laras.protocol.encodeTimers
import com.kotaksempit.laras.protocol.mergeAlarms
import com.kotaksempit.laras.protocol.sameAlarms
import com.kotaksempit.laras.zone.CityTables
import com.kotaksempit.laras.zone.ZonePlan
import com.kotaksempit.laras.zone.planZoneSync
import com.kotaksempit.laras.zone.worldIsOnMain
import java.io.IOException
import java.time.Clock
import java.time.LocalDateTime
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.math.abs

sealed interface SessionResult {
    /**
     * [autoAdjust] is the watch's auto-adjust state; null when it was not touched (scheduled connections) or
     * the model has no such setting (always connected).
     */
    data class Synced(
        val reason: Int,
        val alarms: List<Alarm>,
        val wtCity: Int,
        val autoAdjust: Boolean?,
        val appliedPending: Boolean,
        /** False when pending alarms were sent but the watch did not keep them; [alarms] is then what it holds. */
        val alarmsApplied: Boolean = true,
        /** Null for a model with one dial. */
        val zones: Zones? = null,
        /** Null if the model has no scale for it, or the watch did not tell. */
        val battery: Int? = null,
    ) : SessionResult

    /** The watch is paired to another app id. Nothing was written. */
    data object Mismatch : SessionResult

    data object FindPhone : SessionResult

    data class Failed(val step: String, val cause: Throwable) : SessionResult
}

// DST transaction, as captured from Casio's app: `21 00 kk` opens it, `21 01 kk` closes it. The last byte is the
// kind of change. The watch does not acknowledge `21 00 00` mid-session.
private const val WORLD_DIAL = 1
private const val SWAP = 2
private const val HOME_DIAL = 3
private fun beginning(kind: Int) = byteArrayOf(Cls.DST_TXN.toByte(), 0, kind.toByte())
private fun ending(kind: Int) = byteArrayOf(Cls.DST_TXN.toByte(), 1, kind.toByte())

// Seen on the watch: a hand needs up to 4 s across the small dial, the date 9 s for a day ahead and 25 s for a day
// back, which is 35 ms a step, and the search for the place of the main dial's hands 10 to 39 s.
private const val TURN_MS = 30_000L
private const val STEP_MS = 100L

/** To its place, for which the mode hand may have almost a day to go back. */
private const val TAKE_MS = 60_000L
private const val FIND_HANDS_MS = 90_000L

/** The watch answered with something else than we know; asking again will not help. */
class NotUnderstood(what: String) : IOException("$what not understood")

/** What the watch [held] after a change, and whether that is what was asked for. */
class ProfileReply(val held: Profile, val kept: Boolean)

/** One connection's worth of talking to the watch: the sync sequence of protocol §1.7, plus live edits. */
class SyncSession(
    private val io: WatchIo,
    private val tables: CityTables,
    private val clock: Clock,
    private val appId: ByteArray,
    private val model: WatchModel = WatchModel.MTG_B4000,
) {
    private var step = ""

    /** What the watch shows since it was last written, or as given to [run]. */
    var zones: Zones? = null
        private set
    private var plan: ZonePlan? = null

    /** [before] is what the dials showed after the last session. */
    suspend fun run(firstPairing: Boolean, pending: PendingEdits, before: Zones? = null): SessionResult = attempt {
        zones = before
        step = "handshake"
        val reason: Int
        if (firstPairing) {
            io.read(Cls.WATCH_NAME)
            reason = readReason()
            io.write(encodeAppInfo(appId))
        } else {
            if (!appInfoMatches(io.read(Cls.APP_INFO), appId)) return SessionResult.Mismatch
            reason = readReason()
        }
        if (reason == Reason.FIND_PHONE || reason == Reason.FIND_PHONE_ALWAYS) return SessionResult.FindPhone

        step = "sble"
        val autoAdjust = writeSettings(reason, firstPairing, pending.autoAdjust)

        step = "alarm"
        val original = model.alarmClasses.map { io.read(it) }
        var alarms = original.flatMap(::decodeAlarms)
        var alarmsApplied = true
        pending.alarms?.map { it.toAlarm() }?.let { edited ->
            val new = mergeAlarms(alarms, edited, pending.alarmsChanged)
            alarmsApplied = writeAlarms(encodeAll(original, new))
            alarms = if (alarmsApplied) new else readAlarms()
        }

        step = "battery"
        val battery = readBattery()

        step = "dst"
        val wtCity = writeZonesOrSkipCity(pending.wtCity?.takeUnless { swapped() })

        step = "time"
        writeTime()

        SessionResult.Synced(
            reason = reason,
            alarms = alarms,
            wtCity = wtCity,
            autoAdjust = autoAdjust,
            appliedPending = pending.autoAdjust == null || autoAdjust != null || model.alwaysConnected,
            alarmsApplied = alarmsApplied,
            zones = zones,
            battery = battery,
        )
    }

    /** An extra: a sync goes on without it. Null too for a level that means nothing. */
    private suspend fun readBattery(): Int? {
        val scale = model.battery ?: return null
        return try {
            io.read(Cls.CONDITION).firstOrNull()?.let { it.toInt() and 0xFF }?.takeIf { scale.bars(it) != null }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** Whether the main dial shows the world city now. */
    private suspend fun swapped(): Boolean =
        model.hasTwoDials && worldIsOnMain(DstWatchState.decode(io.read(Cls.DST_STATE)), zones, clock.zone, tables)

    private suspend fun writeTime() = io.write(encodeCurrentTime(mainTime()))

    /** On the main dial. */
    private fun mainTime(): LocalDateTime = plan?.mainTime(clock.instant()) ?: LocalDateTime.now(clock)

    /**
     * Reads the `11` settings and writes them back where Casio's app does. Returns the auto-adjust state, if known.
     * An always-connected watch gets its own settings back unchanged: the MTG edits do not apply to it.
     */
    private suspend fun writeSettings(reason: Int, firstPairing: Boolean, newAutoAdjust: Boolean?): Boolean? {
        if (model.alwaysConnected) {
            if (reason == Reason.PAIRING_ALWAYS || reason == Reason.RECONNECT_ALWAYS) {
                io.write(Sble(io.read(Cls.SBLE)).encode())
            }
            return null
        }
        if (reason == Reason.AUTO || reason == Reason.GET_TIME) return null
        var sble = Sble(io.read(Cls.SBLE)).forUserConnect(firstPairing)
        newAutoAdjust?.let { sble = sble.withAutoAdjust(it) }
        io.write(sble.encode())
        return sble.autoAdjustEnabled
    }

    /** One write per alarm class, dealing [alarms] out in order over the payloads read from the watch. */
    private fun encodeAll(original: List<ByteArray>, alarms: List<Alarm>): List<ByteArray> {
        var next = 0
        return original.mapIndexed { i, payload ->
            val mine = alarms.drop(next)
            next += decodeAlarms(payload).size
            encodeAlarms(payload, mine, model.alarmClasses[i])
        }
    }

    /** Throws if the watch does not answer. */
    suspend fun readAlarms(): List<Alarm> = model.alarmClasses.flatMap { decodeAlarms(io.read(it)) }

    /**
     * Writes the [changed] ones (null: all) of [alarms], then reads them back; fails unless the watch reports what
     * was written. [kept] gets all alarms the watch then holds.
     */
    suspend fun applyAlarms(alarms: List<Alarm>, changed: Set<Int>? = null, kept: suspend (List<Alarm>) -> Unit = {}): SessionResult.Failed? = edit("alarm") {
        val original = model.alarmClasses.map { io.read(it) }
        val new = mergeAlarms(original.flatMap(::decodeAlarms), alarms, changed)
        check(writeAlarms(encodeAll(original, new))) { "watch did not keep the alarm" }
        kept(new)
    }

    /** Sends one write per alarm class and reads them back. False if the watch refused or did not keep any. */
    private suspend fun writeAlarms(writes: List<ByteArray>): Boolean = try {
        writes.forEach { io.write(it) }
        model.alarmClasses.zip(writes).all { (cls, w) -> sameAlarms(io.read(cls), w.copyOfRange(1, w.size)) }
    } catch (e: WatchError) {
        false
    }

    /** Throws if the watch does not answer, or with something we do not understand. */
    suspend fun readTimers(): TimerSet {
        val set = if (model.timerSlots == 1) {
            decodePlainTimer(io.read(Cls.TIMER))?.let { s -> TimerSet(listOf(WatchTimer("", s)).filter { it.seconds > 0 }) }
        } else {
            decodeTimers(io.read(Cls.TIMERS), List(model.timerSlots) { io.read(Cls.TIMER_NAME, it + 1) })
        }
        return set ?: throw IOException("timers not understood")
    }

    /** Replaces all timers, stopping a countdown under way. Returns what the watch holds afterwards. */
    suspend fun writeTimers(set: TimerSet): TimerSet {
        if (model.timerSlots == 1) {
            io.write(encodePlainTimer(set.totalSeconds, io.read(Cls.TIMER)))
        } else {
            val settings = io.read(Cls.TIMERS)
            encodeTimerNames(set).forEach { io.write(it) }
            io.write(encodeTimers(set, settings)) // last, as Casio's app does
        }
        return readTimers()
    }

    /** Throws if the watch does not answer, or with something we do not understand. */
    suspend fun readTide(): TideSetting =
        decodeTideSetting(io.read(Cls.TIDE, TIDE_SETTING)) ?: throw IOException("tide setting not understood")

    /** Makes the watch show the port it was just sent, as number [no]. Returns what it shows afterwards. */
    suspend fun choosePort(no: Int): TideSetting {
        val now = io.read(Cls.TIDE, TIDE_SETTING)
        decodeTideSetting(now) ?: throw IOException("tide setting not understood")
        io.write(encodeTideSetting(now, no))
        return readTide()
    }

    /** All settings kept in [message]. Throws if the watch does not answer, or with something we do not understand. */
    suspend fun readSettings(message: List<Int>): Map<Setting, Int> = settingsIn(message, readPart(message))

    /** Gives the settings kept in [message] the values in [wanted]. Returns what the watch holds afterwards. */
    suspend fun changeSettings(message: List<Int>, wanted: Map<Setting, Int>): Map<Setting, Int> {
        val now = readPart(message)
        val held = settingsIn(message, now)
        val new = wanted.entries.fold(now) { p, (setting, value) -> setting.put(p, value) }
        if (new.contentEquals(now)) return held
        if (message.first() == Cls.READINESS) writeMessageSettings(now, held, wanted) else writeOrRefused(byteArrayOf(message.first().toByte()) + new)
        return readSettings(message)
    }

    /** These go one kind at a time, each saying which it is. */
    private suspend fun writeMessageSettings(now: ByteArray, held: Map<Setting, Int>, wanted: Map<Setting, Int>) {
        var payload = now
        wanted.filter { (setting, value) -> held[setting] != value }.entries.groupBy { it.key == Setting.MESSAGES }.forEach { (onOff, changes) ->
            payload = changes.fold(payload) { p, (setting, value) -> setting.put(p, value) }
            payload[0] = (if (onOff) CHANGE_MESSAGES else CHANGE_SCRIPT).toByte()
            writeOrRefused(byteArrayOf(Cls.READINESS.toByte()) + payload)
        }
    }

    /** How long texts may be, and how much of them goes in one write. */
    suspend fun messageForm(): Pair<TextLimits, Int> = textLimits(io.read(Cls.READINESS, MESSAGE_SETTINGS)) to pieceSize(io.read(Cls.CONDITION))

    private suspend fun readPart(message: List<Int>) = io.read(message.first(), *message.drop(1).toIntArray())

    private fun settingsIn(message: List<Int>, payload: ByteArray): Map<Setting, Int> =
        model.settings.filter { it.message == message }.associateWith { it.get(payload) ?: throw NotUnderstood("settings") }

    /** A refusal is no error here: what the watch holds is read afterwards anyway. */
    private suspend fun writeOrRefused(value: ByteArray) {
        try {
            io.write(value)
        } catch (_: WatchError) {
        }
    }

    /**
     * Writes what [change] makes of the watch's profile, if that is different. Throws if the watch does not answer,
     * or with something we do not understand. Not to be logged.
     */
    suspend fun changeProfile(change: suspend (Profile) -> Profile): ProfileReply {
        val now = io.read(Cls.PROFILE)
        val before = decodeProfile(now) ?: throw NotUnderstood("profile")
        val wanted = change(before)
        if (wanted == before) return ProfileReply(before, kept = true)
        writeOrRefused(encodeProfile(now, wanted))
        val held = decodeProfile(io.read(Cls.PROFILE)) ?: throw NotUnderstood("profile")
        return ProfileReply(held, kept = held == wanted)
    }

    /** On two dials only while the main one shows home: the city would have to move there and back again. */
    suspend fun applyWtCity(cityNo: Int): SessionResult.Failed? = edit("dst") {
        check(zones?.worldOnMain != true) { "the main dial shows the world city" }
        writeZones(cityNo)
    }

    /** One of the [edits] at a time, as each is a transaction of its own. The watch then sets its hands by itself. */
    suspend fun applyZones(edits: ZoneEdits): SessionResult.Failed? = edit("dst") {
        val now = checkNotNull(zones) { "not synced" }
        val kind = when {
            edits.worldOnMain != null -> SWAP
            (edits.homeSummer != null) != now.worldOnMain -> HOME_DIAL
            else -> WORLD_DIAL
        }
        try {
            writeZones(newWtCity = null, kind, edits)
        } catch (e: WatchError) {
            io.write(ending(kind))
            throw e
        }
    }

    /** The day of the month in the date window, as long as a hand is out. */
    private var day = 1

    /** Turns [hand] to where it should point. False only of the main dial, where the watch looks for that itself and may not find it. */
    suspend fun takeHand(hand: Hand): Boolean {
        day = mainTime().dayOfMonth
        io.write(OPEN_HANDS)
        io.write(pickHand(hand))
        if (hand == Hand.Home) return found(io.ask(FIND_HANDS, FIND_HANDS_MS))
        io.ask(turnHand(hand, day), TAKE_MS)
        return true
    }

    /** Moves [hand] on the watch, which takes the new place for the right one. */
    suspend fun moveHand(hand: Hand, by: Int) {
        io.ask(turnHand(hand, day, by), TURN_MS + abs(by) * STEP_MS)
        io.write(handIsRight(hand, day))
    }

    /** All hands show the time again. */
    suspend fun leaveHands(): SessionResult.Failed? = edit("hands") {
        io.write(LEAVE_HAND)
        io.write(CLOSE_HANDS)
    }

    suspend fun applyAutoAdjust(enabled: Boolean): SessionResult.Failed? = edit("sble") {
        io.write(Sble(io.read(Cls.SBLE)).withAutoAdjust(enabled).encode())
    }

    /**
     * "Sync now" on an open session: re-sends the current time only. Zones were written when the watch
     * connected; mid-session the MTG ignores `21 00 00` and rejects bare `1E` outside a transaction (hardware).
     */
    suspend fun syncTime(): SessionResult.Failed? = edit("time") { writeTime() }

    /** Re-sends zones, then time, on an open session: the phone's time zone or daylight saving changed. */
    suspend fun syncZones(): SessionResult.Failed? = edit("dst") {
        writeZones(newWtCity = null, WORLD_DIAL)
        step = "time"
        writeTime()
    }

    suspend fun keepAlive(): SessionResult.Failed? = edit("keepalive") { io.read(Cls.SBLE) }

    /** Asks the watch to end the link. Never sent to an always-connected watch. */
    suspend fun terminate(): SessionResult.Failed? = if (model.alwaysConnected) null else edit("terminate") {
        io.write(Sble(io.read(Cls.SBLE)).withTerminate().encode())
    }

    private suspend fun readReason(): Int {
        val reason = connectionReason(io.read(Cls.BLE_FEATURES))
        check(reason >= 0) { "BLE features payload too short" }
        return reason
    }

    /**
     * Protocol §3.3. Edits made while connected run inside a DST transaction, as Casio's app does (§5.2);
     * the first sync of a connection does not, unless it carries a new world city. Returns the world city.
     */
    private suspend fun writeZones(newWtCity: Int?, kind: Int? = WORLD_DIAL.takeIf { newWtCity != null }, edits: ZoneEdits = ZoneEdits()): Int {
        step = "dst"
        kind?.let { io.write(beginning(it)) }
        val watch = DstWatchState.decode(io.read(Cls.DST_STATE))
        val settings = readDstSettings()
        val swapped = model.hasTwoDials && worldIsOnMain(watch, zones, clock.zone, tables)
        val new = planZoneSync(clock.instant(), clock.zone, watch, settings, tables, newWtCity, model, swapped, edits)
        new.writes.forEach { io.write(it) }
        kind?.let { io.write(ending(it)) }
        plan = new
        zones = new.zones
        return new.zones.world
    }

    /**
     * [writeZones], but a city the watch refuses must not cost it its time: then sync without the change. That is
     * a transaction, as is a second try: on a link that had one before, the watch refuses its `1E` outside of them.
     */
    private suspend fun writeZonesOrSkipCity(newWtCity: Int?): Int = try {
        writeZones(newWtCity)
    } catch (e: WatchError) {
        if (newWtCity != null) io.write(ending(WORLD_DIAL))
        writeZones(null, WORLD_DIAL)
    }

    /**
     * `1E` responses keyed by unit. Bare reads alternate units during the connect sequence; later in a
     * session the watch rejects them (`FF 81 1E`, seen on hardware), so fall back to explicit units.
     */
    private suspend fun readDstSettings(): Map<Int, ByteArray> {
        val replies = try {
            List(2) { io.read(Cls.DST_SETTING) }
        } catch (e: WatchError) {
            List(2) { unit -> io.read(Cls.DST_SETTING, unit) }
        }
        return replies.filter { it.isNotEmpty() }.associateBy { it[0].toInt() and 0xFF }
    }

    private suspend inline fun attempt(block: () -> SessionResult): SessionResult = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        SessionResult.Failed(step, e)
    }

    /** Runs a live edit to the end even if the caller is cancelled, so a DST transaction is never left open. */
    private suspend inline fun edit(name: String, crossinline block: suspend () -> Unit): SessionResult.Failed? = try {
        step = name
        withContext(NonCancellable) { block() }
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        SessionResult.Failed(step, e)
    }
}
