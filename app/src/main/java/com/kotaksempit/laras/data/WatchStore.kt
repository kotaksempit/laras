package com.kotaksempit.laras.data

import kotlinx.coroutines.flow.distinctUntilChanged
import com.kotaksempit.laras.sync.OnWatch
import com.kotaksempit.laras.sync.MessageRules
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.kotaksempit.laras.protocol.BodyUnits
import com.kotaksempit.laras.protocol.Person
import com.kotaksempit.laras.protocol.Profile
import com.kotaksempit.laras.protocol.WatchModel
import com.kotaksempit.laras.protocol.mergeProfile
import com.kotaksempit.laras.protocol.Setting
import com.kotaksempit.laras.protocol.units
import com.kotaksempit.laras.protocol.with
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.SecureRandom

private val Context.watchDataStore: DataStore<Preferences> by preferencesDataStore(name = "watch")

fun Context.watchStore(): WatchStore = WatchStore(applicationContext.watchDataStore)

/** Everything stored about one paired watch. */
data class WatchRecord(
    val id: WatchId,
    val address: String,
    val associationId: Int?,
    val snapshot: WatchSnapshot,
    val pending: PendingEdits,
    val log: List<SyncLogEntry>,
    /** What the owner calls it. */
    val name: String = id.model.displayName,
) {
    val model get() = id.model
}

/** What the owner can call a watch: as long as fits on the main page. */
const val WATCH_NAME = 15

/** Persistent state, kept separately for each watch. The app id and background mode are shared. */
class WatchStore(private val ds: DataStore<Preferences>) {
    /** Paired watches, in the order they were added. */
    val watches: Flow<List<WatchRecord>> = ds.data.map { p -> p.paired().mapNotNull { p.record(it) } }

    /** The chosen watch while it is paired, otherwise the first paired one. */
    val selected: Flow<WatchId?> = ds.data.map { p ->
        val paired = p.paired()
        paired.firstOrNull { it.key == p[SELECTED] } ?: paired.firstOrNull()
    }

    val fallbackMode: Flow<Boolean> = ds.data.map { it[FALLBACK] ?: false }

    /** The app's background is black unless this is set. */
    val gray: Flow<Boolean> = ds.data.map { it[GRAY] ?: false }

    /** The run screen looked at last, from 0. */
    val runScreen: Flow<Int> = ds.data.map { it[RUN_SCREEN] ?: 0 }

    /**
     * Moves data from before the app knew more than one watch to the MTG-B4000, and remembers the addresses of watches
     * paired before it knew several of a model. Safe to run every start.
     */
    suspend fun migrate() {
        ds.edit { p ->
            p[OLD_DEVICE]?.let { address ->
                val k = Keys(WatchId(WatchModel.MTG_B4000))
                p[k.device] = address
                p[OLD_ASSOCIATION]?.let { p[k.association] = it }
                p[OLD_SNAPSHOT]?.let { p[k.snapshot] = it }
                p[OLD_PENDING]?.let { p[k.pending] = it }
                p[OLD_LOG]?.let { p[k.log] = it }
            }
            listOf(OLD_DEVICE, OLD_ASSOCIATION, OLD_SNAPSHOT, OLD_PENDING, OLD_LOG).forEach { p.remove(it) }
            p.paired().forEach { p.keepAddress(it) }
        }
    }

    suspend fun record(id: WatchId): WatchRecord? = ds.data.first().record(id)

    suspend fun select(id: WatchId) {
        ds.edit { it[SELECTED] = id.key }
    }

    /** Every watch there may be steps or runs of, paired or not. */
    val known: Flow<List<WatchId>> = ds.data.map { p -> (WatchModel.entries.map { WatchId(it) } + p.ids(DEVICE) + p.ids(ADDRESS)).distinct() }

    /** The watch with this [address], also if it was forgotten. */
    suspend fun at(address: String): WatchId? = ds.data.first().at(address)

    /**
     * The watch with this [address]: the one it always was, or a new one. The first of a model may have steps and runs
     * from before the app kept addresses. Gives it a name and, unless it is paired, [place] in the list or else the last.
     */
    suspend fun enter(model: WatchModel, address: String, place: Int? = null): WatchId {
        var id = WatchId(model)
        ds.edit { p ->
            p.paired().forEach { p.keepAddress(it) }
            id = p.at(address) ?: generateSequence(1) { it + 1 }.map { WatchId(model, it) }.first { p[Keys(it).address] == null }
            val k = Keys(id)
            p[k.address] = address
            if (p[k.device] == null) p[k.order] = place ?: ((p.paired().maxOfOrNull { p[Keys(it).order] ?: 0 } ?: 0) + 1)
            val name = p[k.name]
            val given = Regex(Regex.escape(id.model.displayName) + "( \\d+)?")
            if (name == null || name.matches(given) && name in p.namesBut(id)) p[k.name] = p.freeName(id)
        }
        return id
    }

    /** Where it is in the list, for [enter]. */
    suspend fun placeOf(id: WatchId): Int = ds.data.first()[Keys(id).order] ?: 0

    /** Up to [WATCH_NAME] characters; nothing brings back the model's name. */
    suspend fun rename(id: WatchId, name: String) {
        ds.edit { p -> p[Keys(id).name] = name.trim().take(WATCH_NAME).trim().ifEmpty { p.freeName(id) } }
    }

    private fun Preferences.at(address: String): WatchId? =
        (ids(ADDRESS) + ids(DEVICE)).find { id -> Keys(id).let { this[it.address] ?: this[it.device] }.equals(address, ignoreCase = true) }

    /** Those that have an entry called [what]. */
    private fun Preferences.ids(what: String): List<WatchId> =
        asMap().keys.mapNotNull { key -> key.name.takeIf { it.endsWith(what) }?.let { WatchId.of(it.removeSuffix(what)) } }

    private fun Preferences.paired(): List<WatchId> =
        ids(DEVICE).sortedWith(compareBy({ this[Keys(it).order] ?: 0 }, { it.model }, { it.n }))

    private fun MutablePreferences.keepAddress(id: WatchId) {
        val k = Keys(id)
        this[k.device]?.let { this[k.address] = it }
    }

    private fun Preferences.nameOf(id: WatchId) = this[Keys(id).name] ?: id.model.displayName

    private fun Preferences.namesBut(id: WatchId) = paired().filter { it != id }.map { nameOf(it) }

    /** The model, with a number if another paired watch is called that. */
    private fun Preferences.freeName(id: WatchId): String {
        val taken = namesBut(id)
        return generateSequence(1) { it + 1 }.map { if (it == 1) id.model.displayName else "${id.model.displayName} $it" }.first { it !in taken }
    }

    suspend fun setDevice(id: WatchId, address: String, associationId: Int?) {
        val k = Keys(id)
        ds.edit {
            it[k.device] = address
            if (associationId == null) it.remove(k.association) else it[k.association] = associationId
        }
    }

    suspend fun updateSnapshot(id: WatchId, f: (WatchSnapshot) -> WatchSnapshot) {
        val key = Keys(id).snapshot
        ds.edit { it[key] = storeJson.encodeToString(f(decode(it[key]) ?: WatchSnapshot())) }
    }

    suspend fun updatePending(id: WatchId, f: (PendingEdits) -> PendingEdits) {
        val key = Keys(id).pending
        ds.edit { it[key] = storeJson.encodeToString(f(decode(it[key]) ?: PendingEdits())) }
    }

    suspend fun appendLog(id: WatchId, e: SyncLogEntry) {
        val key = Keys(id).log
        ds.edit { it[key] = storeJson.encodeToString(appendCapped(decode<List<SyncLogEntry>>(it[key]) ?: emptyList(), e)) }
    }

    /** The messages the watch may have, or should not get again. */
    fun messages(id: WatchId): Flow<List<OnWatch>> = ds.data.map { decode<List<OnWatch>>(it[Keys(id).messages]).orEmpty() }.distinctUntilChanged()

    suspend fun updateMessages(id: WatchId, f: (List<OnWatch>) -> List<OnWatch>) {
        val key = Keys(id).messages
        ds.edit { it[key] = storeJson.encodeToString(f(decode<List<OnWatch>>(it[key]).orEmpty())) }
    }

    /** Which notifications of the phone go to the watches. */
    val messageRules: Flow<MessageRules> = ds.data.map { decode<MessageRules>(it[RULES]) ?: MessageRules() }.distinctUntilChanged()

    suspend fun updateMessageRules(f: (MessageRules) -> MessageRules) {
        ds.edit { it[RULES] = storeJson.encodeToString(f(decode<MessageRules>(it[RULES]) ?: MessageRules())) }
    }

    /** The apps that sent something in the last weeks, and when. */
    val senders: Flow<Map<String, Long>> = ds.data.map { decode<Map<String, Long>>(it[SENDERS]).orEmpty() }.distinctUntilChanged()

    /** Writes only what is worth it: the order by day will do. */
    suspend fun addSenders(now: Map<String, Long>) {
        val known = senders.first()
        if (now.all { (app, at) -> at - (known[app] ?: 0) < SENDER_STEP_MS }) return
        ds.edit { p ->
            val all = decode<Map<String, Long>>(p[SENDERS]).orEmpty() + now
            val from = all.values.max() - SENDER_KEPT_MS
            p[SENDERS] = storeJson.encodeToString(all.filterValues { it > from })
        }
    }

    /** Forgets one watch and everything stored about it but its name and address, by which it is known again. */
    suspend fun clearWatch(id: WatchId) {
        ds.edit { p ->
            // Not on the watch yet, but chosen all the same: for when it is paired again.
            val waiting = decode<PendingEdits>(p[Keys(id).pending])?.settings.orEmpty()
            if (waiting.isNotEmpty() && id.model.hasProfile) p[SETTINGS] = storeJson.encodeToString(p.settings() + waiting)
            p.keepAddress(id)
            Keys(id).all.forEach { p.remove(it) }
            if (p[ABOUT] == id.key) p.remove(ABOUT)
        }
    }

    /** This install's 10-byte app id, sent to the watch in the 0x22 handshake. */
    suspend fun appId(): ByteArray {
        ds.data.first()[APP_ID]?.let { return it.hexToByteArray() }
        var id = ""
        ds.edit { prefs ->
            id = prefs[APP_ID] ?: ByteArray(10).also(SecureRandom()::nextBytes).toHexString()
            prefs[APP_ID] = id
        }
        return id.hexToByteArray()
    }

    /** The wearer, for all watches; null until a watch or the owner has told. Kept when a watch is forgotten. */
    val person: Flow<Person?> = ds.data.map { p -> decode<Person>(p[PERSON]) }

    /**
     * Brings the app's profile together with what the watch [held] just now, and returns what the watch should hold;
     * null if there is no profile. All in one step, so that nothing can get between.
     */
    suspend fun mergePerson(id: WatchId, held: Profile): Profile? {
        val key = Keys(id).snapshot
        var wanted: Profile? = null
        ds.edit { p ->
            val snapshot = decode(p[key]) ?: WatchSnapshot()
            val person = decode<Person>(p[PERSON])
            val last = snapshot.profile
            val units = decode<BodyUnits>(p[UNITS])
            // Given with a profile only: without one there is nothing to convert.
            val due = snapshot.unitsDue?.takeIf { it != held.units && person != null }
            val target = if (due == null) held else held.with(due)
            val merged = mergeProfile(person, last, snapshot.profileSent, target) ?: return@edit
            // While others are due, what the watch holds is only what it held before.
            if (units == null || last != null && last.units != held.units && snapshot.unitsDue == null) p.shareUnits(id, held.units)
            wanted = merged.profile
            p[PERSON] = storeJson.encodeToString(merged.person)
            val sent = merged.profile.takeIf { it != held }
            p[key] = storeJson.encodeToString(snapshot.copy(profile = held, profileSent = sent, unitsDue = due))
        }
        return wanted
    }

    /** [f] may return null for no change. */
    suspend fun updatePerson(f: (Person?) -> Person?) {
        ds.edit { p -> f(decode(p[PERSON]))?.let { p[PERSON] = storeJson.encodeToString(it) } }
    }

    /** Units and settings as last changed, here or on any watch: for watches paired from now on, and the shared ones for all. */
    val units: Flow<BodyUnits?> = ds.data.map { p -> decode<BodyUnits>(p[UNITS]) }
    val settings: Flow<Map<Setting, Int>> = ds.data.map { it.settings() }

    private fun Preferences.settings(): Map<Setting, Int> = decode(this[SETTINGS]) ?: emptyMap()

    /** Tells when what all watches share has changed. */
    val shared: Flow<Any> = ds.data.map { p -> p.settings().filterKeys { it.shared } to p[UNITS] }.distinctUntilChanged()

    /** Leaves the shared ones of [news], from the watch [from], waiting for the other watches that hold something else. */
    private fun MutablePreferences.share(from: WatchId, news: Map<Setting, Int>) {
        val shared = news.filterKeys { it.shared }
        if (shared.isEmpty()) return
        this[SETTINGS] = storeJson.encodeToString(settings() + shared)
        others(from).forEach { k ->
            val pending = decode(this[k.pending]) ?: PendingEdits()
            val held = decode<WatchSnapshot>(this[k.snapshot])?.settings.orEmpty() + pending.settings
            val due = shared.filter { (s, v) -> held[s] != v }
            if (due.isNotEmpty()) this[k.pending] = storeJson.encodeToString(pending.copy(settings = pending.settings + due))
        }
    }

    /** The same for the units kept with the profile. */
    private fun MutablePreferences.shareUnits(from: WatchId, units: BodyUnits) {
        this[UNITS] = storeJson.encodeToString(units)
        others(from).forEach { k ->
            val snapshot = decode(this[k.snapshot]) ?: WatchSnapshot()
            if ((snapshot.unitsDue ?: snapshot.profile?.units) != units) this[k.snapshot] = storeJson.encodeToString(snapshot.copy(unitsDue = units))
        }
    }

    private fun Preferences.others(than: WatchId): List<Keys> = paired().filter { it != than && it.model.hasProfile }.map(::Keys)

    /** Settings chosen here for [id], and for the others too where they are shared. [f] is given those still waiting. */
    suspend fun chooseSettings(id: WatchId, f: (Map<Setting, Int>) -> Map<Setting, Int>) {
        val key = Keys(id).pending
        ds.edit { p ->
            val pending = decode(p[key]) ?: PendingEdits()
            val new = f(pending.settings)
            p[key] = storeJson.encodeToString(pending.copy(settings = pending.settings + new))
            p.share(id, new)
        }
    }

    /** The watch [id] has just taken these [units]; the others are to follow. */
    suspend fun chooseUnits(id: WatchId, units: BodyUnits) {
        val key = Keys(id).snapshot
        ds.edit { p ->
            p[key] = storeJson.encodeToString((decode(p[key]) ?: WatchSnapshot()).copy(unitsDue = null))
            p.shareUnits(id, units)
        }
    }

    /** What [id] was just seen to hold. What was changed there, or is new to the app, is also for later watches, or for all. */
    suspend fun takeSettings(id: WatchId, held: Map<Setting, Int>) {
        val key = Keys(id).snapshot
        ds.edit { p ->
            val snapshot = decode(p[key]) ?: WatchSnapshot()
            val known = p.settings()
            // While a shared one waits, the watch holds an older choice.
            val waiting = decode<PendingEdits>(p[Keys(id).pending])?.settings.orEmpty().filterKeys { it.shared }
            val news = held.filter { (s, v) -> s !in waiting && (s !in known || s in snapshot.settings && snapshot.settings[s] != v) }
            if (id.model.hasProfile) p[SETTINGS] = storeJson.encodeToString(known + news) // those of the others stay with them
            p[key] = storeJson.encodeToString(snapshot.copy(settings = snapshot.settings + held))
            p.share(id, news)
        }
    }

    /** Leaves everything the app knows waiting for a newly paired watch. */
    suspend fun giveSettings(id: WatchId) {
        if (!id.model.hasProfile) return
        val all = settings.first()
        val units = units.first()
        updatePending(id) { it.copy(settings = all) }
        updateSnapshot(id) { it.copy(unitsDue = units) }
    }

    /** Whether to show the welcome page: until it was seen, and not to someone who had a watch here already. */
    val welcomeDue: Flow<Boolean> = ds.data.map { p -> p[WELCOMED] != true && p.ids(ADDRESS).isEmpty() && p.ids(DEVICE).isEmpty() }

    suspend fun welcomed() {
        ds.edit { it[WELCOMED] = true }
    }

    /** The paired watch to ask the owner about themselves for, if they have not answered yet. */
    val aboutDue: Flow<WatchId?> = ds.data.map { p -> p[ABOUT]?.let { WatchId.of(it) }?.takeIf { it in p.paired() } }

    /** Asks once [id] is paired, if it uses a profile and the app has none. */
    suspend fun askAbout(id: WatchId) {
        if (id.model.hasProfile) ds.edit { if (it[PERSON] == null) it[ABOUT] = id.key }
    }

    /** The owner leaves it at what the watch has. */
    suspend fun askedAbout() {
        ds.edit { it.remove(ABOUT) }
    }

    /**
     * What the owner said about themselves, all in one step. [units], if changed, and [settings] wait for [id] and the
     * other watches, and are for later ones too. [person] is given the present one.
     */
    suspend fun tell(id: WatchId, units: BodyUnits?, settings: Map<Setting, Int>, person: (Person?) -> Person) {
        val k = Keys(id)
        ds.edit { p ->
            p.remove(ABOUT)
            p[PERSON] = storeJson.encodeToString(person(decode(p[PERSON])))
            p[SETTINGS] = storeJson.encodeToString(p.settings() + settings)
            val pending = decode(p[k.pending]) ?: PendingEdits()
            p[k.pending] = storeJson.encodeToString(pending.copy(settings = pending.settings + settings))
            p.share(id, settings)
            if (units != null) {
                p.shareUnits(id, units)
                p[k.snapshot] = storeJson.encodeToString((decode(p[k.snapshot]) ?: WatchSnapshot()).copy(unitsDue = units))
            }
        }
    }

    suspend fun setFallbackMode(on: Boolean) {
        ds.edit { it[FALLBACK] = on }
    }

    suspend fun setGray(on: Boolean) {
        ds.edit { it[GRAY] = on }
    }

    suspend fun setRunScreen(n: Int) {
        ds.edit { it[RUN_SCREEN] = n }
    }

    private fun Preferences.record(id: WatchId): WatchRecord? {
        val k = Keys(id)
        return WatchRecord(
            id = id,
            address = this[k.device] ?: return null,
            associationId = this[k.association],
            snapshot = decode(this[k.snapshot]) ?: WatchSnapshot(),
            pending = decode(this[k.pending]) ?: PendingEdits(),
            log = decode(this[k.log]) ?: emptyList(),
            name = nameOf(id),
        )
    }

    private inline fun <reified T> decode(s: String?): T? =
        s?.let { runCatching { storeJson.decodeFromString<T>(it) }.getOrNull() }

    private class Keys(id: WatchId) {
        /** Its address while it is paired. */
        val device = stringPreferencesKey("${id.key}$DEVICE")
        val association = intPreferencesKey("${id.key}.association")
        val snapshot = stringPreferencesKey("${id.key}.snapshot")
        val pending = stringPreferencesKey("${id.key}.pending")
        val log = stringPreferencesKey("${id.key}.log")
        val order = intPreferencesKey("${id.key}.order")
        val messages = stringPreferencesKey("${id.key}.messages")
        val all = listOf(device, association, snapshot, pending, log, order, messages)

        /** These stay when it is forgotten. */
        val address = stringPreferencesKey("${id.key}$ADDRESS")
        val name = stringPreferencesKey("${id.key}.name")
    }

    private companion object {
        const val DEVICE = ".device"
        const val ADDRESS = ".address"
        val APP_ID = stringPreferencesKey("app_id")
        val FALLBACK = booleanPreferencesKey("fallback")
        val GRAY = booleanPreferencesKey("gray")
        val RUN_SCREEN = intPreferencesKey("run_screen")
        val SELECTED = stringPreferencesKey("selected")
        val PERSON = stringPreferencesKey("person")
        val UNITS = stringPreferencesKey("units")
        val SETTINGS = stringPreferencesKey("settings")
        val WELCOMED = booleanPreferencesKey("welcomed")
        val ABOUT = stringPreferencesKey("about")
        val RULES = stringPreferencesKey("message_rules")
        val SENDERS = stringPreferencesKey("message_senders")
        const val SENDER_STEP_MS = 3_600_000L
        const val SENDER_KEPT_MS = 30 * 24 * 3_600_000L

        // Single-watch keys, read only by [migrate].
        val OLD_DEVICE = stringPreferencesKey("device")
        val OLD_ASSOCIATION = intPreferencesKey("association")
        val OLD_SNAPSHOT = stringPreferencesKey("snapshot")
        val OLD_PENDING = stringPreferencesKey("pending")
        val OLD_LOG = stringPreferencesKey("log")
    }
}
