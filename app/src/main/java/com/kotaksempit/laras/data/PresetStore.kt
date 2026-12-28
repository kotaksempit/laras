package com.kotaksempit.laras.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.kotaksempit.laras.protocol.TimerSet
import com.kotaksempit.laras.protocol.WatchModel
import com.kotaksempit.laras.protocol.asSent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable

private val Context.timerDataStore: DataStore<Preferences> by preferencesDataStore(name = "timers")

fun Context.presetStore(): PresetStore = PresetStore(applicationContext.timerDataStore)

/** Timers made on the phone, to be put on the watch as they are. */
@Serializable
data class Preset(val id: String, val name: String, val set: TimerSet)

@Serializable
data class Presets(
    val list: List<Preset> = emptyList(),
    /** The preset last sent, and what it was then: it may have been changed since. For the one watch there was at first. */
    val sentId: String? = null,
    val sentSet: TimerSet? = null,
    /** The same for the other watches, by [WatchId.key]. */
    val sent: Map<String, Sent> = emptyMap(),
) {
    /** With what was last sent to the watch [id]. */
    fun on(id: WatchId): Presets =
        if (id == FIRST) this else copy(sentId = sent[id.key]?.id, sentSet = sent[id.key]?.set)

    /** The preset that [set] is; of several equal ones, the one last sent. */
    fun holding(set: TimerSet): Preset? = (list.filter { it.id == sentId } + list).find { it.set.asSent() == set }
}

@Serializable
data class Sent(val id: String, val set: TimerSet)

private val FIRST = WatchId(WatchModel.GBX_100)

/** Kept when a watch is forgotten. */
class PresetStore(private val ds: DataStore<Preferences>) {
    val presets: Flow<Presets> = ds.data.map { it.presets() }

    /** Adds [p], or replaces the one with its id. */
    suspend fun save(p: Preset) = change { all ->
        if (all.list.any { it.id == p.id }) all.copy(list = all.list.map { if (it.id == p.id) p else it }) else all.copy(list = all.list + p)
    }

    suspend fun delete(id: String) = change { all -> all.copy(list = all.list.filter { it.id != id }) }

    suspend fun sent(id: WatchId, p: Preset) = change {
        if (id == FIRST) it.copy(sentId = p.id, sentSet = p.set.asSent()) else it.copy(sent = it.sent + (id.key to Sent(p.id, p.set.asSent())))
    }

    private suspend fun change(f: (Presets) -> Presets) {
        ds.edit { it[KEY] = storeJson.encodeToString(f(it.presets())) }
    }

    private fun Preferences.presets(): Presets =
        this[KEY]?.let { runCatching { storeJson.decodeFromString<Presets>(it) }.getOrNull() } ?: Presets()

    private companion object {
        val KEY = stringPreferencesKey("presets")
    }
}

/** What the watch holds, in terms of the presets. */
sealed interface OnWatch {
    /** Not read yet. */
    data object Unknown : OnWatch
    data object Empty : OnWatch
    data class Is(val preset: Preset) : OnWatch

    /** As [preset] was when it was sent; it has been changed since. */
    data class Older(val preset: Preset) : OnWatch

    /** Set by hand, or a preset we no longer have. */
    data class Other(val set: TimerSet) : OnWatch
}

fun onWatch(watch: TimerSet?, presets: Presets): OnWatch {
    if (watch == null) return OnWatch.Unknown
    if (watch.timers.isEmpty()) return OnWatch.Empty
    val sent = presets.list.find { it.id == presets.sentId }
    val same = presets.holding(watch)
    return when {
        same != null -> OnWatch.Is(same)
        sent != null && presets.sentSet == watch -> OnWatch.Older(sent)
        else -> OnWatch.Other(watch)
    }
}
