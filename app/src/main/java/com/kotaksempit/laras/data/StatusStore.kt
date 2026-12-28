package com.kotaksempit.laras.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.kotaksempit.laras.protocol.BatteryScale
import com.kotaksempit.laras.protocol.SLOT_S
import com.kotaksempit.laras.protocol.StatusLog
import com.kotaksempit.laras.protocol.StatusSlot
import com.kotaksempit.laras.protocol.StatusWindow
import com.kotaksempit.laras.protocol.WINDOW_S
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

private val Context.statusDataStore: DataStore<Preferences> by preferencesDataStore(name = "status")

/** All watches are in one file, as with the steps. */
fun Context.statusStore(id: WatchId): StatusStore = StatusStore(applicationContext.statusDataStore, if (id.n == 1) "" else "${id.key}/")

/** Everything a watch has noted about itself, keyed as in [StatusLog]. */
data class StatusData(
    val slots: Map<Long, StatusSlot> = emptyMap(),
    val windows: Map<Long, StatusWindow> = emptyMap(),
    val readAtMs: Long? = null,
    /** Oldest first. */
    val checks: List<SelfCheck> = emptyList(),
)

@Serializable
private data class Window(val b: Int? = null, val t: Int? = null, val p: Int? = null)

/** Slots are as the watch has them, in hex: there may be more to learn from them. */
@Serializable
private data class StatusMonth(val slots: Map<Long, String> = emptyMap(), val windows: Map<Long, Window> = emptyMap())

private const val CHECKS_KEPT = 100

/** What one watch noted, one entry per month. The watch forgets it once it was read, so this is the only copy. */
class StatusStore(private val ds: DataStore<Preferences>, private val prefix: String = "") {
    val data: Flow<StatusData> = ds.data.map { p -> p.all { text -> runCatching { decode(text) }.getOrNull() } }

    /** Adds what was read [at] this moment. All or nothing; throws rather than replace what it cannot read. */
    suspend fun save(log: StatusLog, at: Instant) {
        ds.edit { p ->
            log.slots.entries.groupBy { monthOf(it.key * SLOT_S) }.forEach { (month, new) ->
                p.update(month) { m ->
                    m.copy(slots = m.slots + new.associate { (k, slot) -> k to ((m.slots[k]?.let { unhex(it) + slot } ?: slot).hex()) })
                }
            }
            log.windows.entries.groupBy { monthOf(it.key * WINDOW_S) }.forEach { (month, new) ->
                p.update(month) { m ->
                    m.copy(
                        windows = m.windows + new.associate { (k, w) ->
                            val old = m.windows[k]
                            k to Window(w.battery ?: old?.b, w.temperature ?: old?.t, w.power ?: old?.p)
                        },
                    )
                }
            }
            p[readAt] = at.toEpochMilli()
        }
    }

    /**
     * Judges the watch by what is stored and notes the result, unless it is too early for that. By itself only once a day, or
     * when something changed; [always] if the owner asked.
     */
    suspend fun check(at: Instant, zone: ZoneId, scale: BatteryScale, always: Boolean) {
        ds.edit { p ->
            val data = p.all(::decode)
            val now = selfCheck(data, at, zone, scale) ?: return@edit
            val last = data.checks.lastOrNull()
            val sameDay = last != null && Instant.ofEpochMilli(last.atMs).atZone(zone).toLocalDate() == at.atZone(zone).toLocalDate()
            if (always || !sameDay || last.copy(atMs = now.atMs) != now) {
                p[checksKey] = storeJson.encodeToString(appendCapped(data.checks, now, CHECKS_KEPT))
            }
        }
    }

    private fun Preferences.all(decode: (String) -> StatusMonth?): StatusData {
        val months = asMap().filterKeys { it.name.startsWith(prefix + MONTH) }.values.mapNotNull { decode(it as String) }
        return StatusData(
            months.flatMap { it.slots.entries }.associate { it.key to unhex(it.value) },
            months.flatMap { it.windows.entries }.associate { (k, w) -> k to StatusWindow(w.b, w.t, w.p) },
            this[readAt],
            this[checksKey]?.let { runCatching { storeJson.decodeFromString<List<SelfCheck>>(it) }.getOrNull() } ?: emptyList(),
        )
    }

    private fun decode(text: String) = storeJson.decodeFromString<StatusMonth>(text)

    private fun StatusSlot.hex() = bytes.joinToString("") { "%02x".format(it) }

    private fun unhex(text: String) = StatusSlot(text.chunked(2).map { it.toInt(16) })

    private fun monthOf(epochSecond: Long): YearMonth = YearMonth.from(Instant.ofEpochSecond(epochSecond).atZone(ZoneOffset.UTC))

    private fun MutablePreferences.update(month: YearMonth, f: (StatusMonth) -> StatusMonth) {
        val key = stringPreferencesKey("$prefix$MONTH$month")
        this[key] = storeJson.encodeToString(f(this[key]?.let(::decode) ?: StatusMonth()))
    }

    private val readAt = longPreferencesKey("${prefix}read_at")
    private val checksKey = stringPreferencesKey("${prefix}checks")

    private companion object {
        const val MONTH = "m."
    }
}
