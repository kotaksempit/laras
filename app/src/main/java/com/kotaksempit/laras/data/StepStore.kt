package com.kotaksempit.laras.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.kotaksempit.laras.protocol.StepRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

private val Context.stepDataStore: DataStore<Preferences> by preferencesDataStore(name = "steps")

/** All watches are in one file; the first of a model without a prefix, as when there was only one. */
fun Context.stepStore(id: WatchId): StepStore = StepStore(applicationContext.stepDataStore, if (id.n == 1) "" else "${id.key}/")

/** Everything known about a watch's steps. Hours are UTC epoch hours, as in [StepRecord]. */
data class StepData(
    val hours: Map<Long, Int> = emptyMap(),
    /** The watch's own last total for each local day. */
    val totals: Map<LocalDate, Int> = emptyMap(),
    /** The count last sent to Health Connect for each hour. */
    val sent: Map<Long, Int> = emptyMap(),
    val readAtMs: Long? = null,
    /** Whether hours go to Health Connect; the same for all watches. */
    val health: Boolean = false,
)

@Serializable
private data class Month(
    val steps: Map<Long, Int> = emptyMap(),
    val calories: Map<Long, Int> = emptyMap(),
    val sent: Map<Long, Int> = emptyMap(),
)

/** Hours from [first] until before [end]. */
@Serializable
private data class Hours(val first: Long, val end: Long) {
    operator fun contains(hour: Long) = hour in first until end
}

/** The days the owner deleted, with the hours they had, so that they do not come back. */
@Serializable
private data class Deleted(val days: Map<String, Hours> = emptyMap()) {
    operator fun contains(hour: Long) = days.values.any { hour in it }
}

@Serializable
private data class Totals(val steps: Map<String, Int> = emptyMap(), val calories: Map<String, Int> = emptyMap())

/**
 * Step history of one watch, one entry per month, apart from the watch settings and kept when a watch is forgotten, until the
 * owner deletes a day of it.
 * Counts only ever grow, so receiving the same hours twice changes nothing.
 */
class StepStore(private val ds: DataStore<Preferences>, private val prefix: String = "") {
    val data: Flow<StepData> = ds.data.map { p ->
        val months = p.asMap().filterKeys { it.name.startsWith(prefix + MONTH) }.values
            .mapNotNull { text -> runCatching { storeJson.decodeFromString<Month>(text as String) }.getOrNull() }
        val totals = runCatching { p.totals() }.getOrNull() ?: Totals()
        StepData(
            hours = months.flatMap { it.steps.entries }.associate { it.key to it.value },
            totals = totals.steps.mapKeys { LocalDate.parse(it.key) },
            sent = months.flatMap { it.sent.entries }.associate { it.key to it.value },
            readAtMs = p[readAt],
            health = p[HEALTH] ?: false,
        )
    }

    /** Adds what the watch sent at [at]. All or nothing; throws rather than replace history it cannot read. */
    suspend fun save(r: StepRecord, at: Instant, zone: ZoneId) {
        ds.edit { p ->
            val deleted = p.deleted()
            (r.hours.keys + r.hourCalories.keys).filter { it !in deleted }.groupBy(::monthOf).forEach { (month, hours) ->
                p.update(month) { m ->
                    m.copy(
                        steps = m.steps.grow(r.hours.filterKeys { it in hours }),
                        calories = m.calories.grow(r.hourCalories.filterKeys { it in hours }),
                    )
                }
            }
            val day = r.time.atZone(zone).toLocalDate().toString()
            val old = p.totals()
            if (day !in deleted.days) {
                p[totalsKey] = storeJson.encodeToString(
                    Totals(
                        steps = old.steps.grow(listOfNotNull(r.total?.let { day to it }).toMap()),
                        calories = old.calories.grow(listOfNotNull(r.calories?.let { day to it }).toMap()),
                    ),
                )
            }
            p[readAt] = at.toEpochMilli()
        }
    }

    suspend fun setHealth(on: Boolean) {
        ds.edit { it[HEALTH] = on }
    }

    /** Removes [day], as it is in [zone], for good. What Health Connect has stays there. */
    suspend fun delete(day: LocalDate, zone: ZoneId) {
        ds.edit { p ->
            val hours = Hours(firstHour(day, zone), firstHour(day.plusDays(1), zone))
            setOf(monthOf(hours.first), monthOf(hours.end - 1)).filter { monthKey(it) in p }.forEach { month ->
                p.update(month) { m ->
                    m.copy(
                        steps = m.steps.filterKeys { it !in hours },
                        calories = m.calories.filterKeys { it !in hours },
                        sent = m.sent.filterKeys { it !in hours },
                    )
                }
            }
            val totals = p.totals()
            p[totalsKey] = storeJson.encodeToString(Totals(totals.steps - day.toString(), totals.calories - day.toString()))
            p[deletedKey] = storeJson.encodeToString(Deleted(p.deleted().days + (day.toString() to hours)))
        }
    }

    /** Remembers the counts Health Connect now has. */
    suspend fun markSent(hours: Map<Long, Int>) {
        ds.edit { p ->
            val deleted = p.deleted()
            hours.entries.filter { it.key !in deleted }.groupBy { monthOf(it.key) }.forEach { (month, sent) ->
                p.update(month) { m -> m.copy(sent = m.sent + sent.associate { it.key to it.value }) }
            }
        }
    }

    private fun <K> Map<K, Int>.grow(new: Map<K, Int>): Map<K, Int> = this + new.mapValues { (k, n) -> maxOf(n, this[k] ?: 0) }

    /** The first hour that begins on [day]. */
    private fun firstHour(day: LocalDate, zone: ZoneId): Long = Math.floorDiv(day.atStartOfDay(zone).toEpochSecond() + 3599, 3600L)

    private fun monthKey(month: YearMonth) = stringPreferencesKey("$prefix$MONTH$month")

    private fun monthOf(hour: Long): YearMonth = YearMonth.from(Instant.ofEpochSecond(hour * 3600).atZone(ZoneOffset.UTC))

    private fun MutablePreferences.update(month: YearMonth, f: (Month) -> Month) {
        val key = monthKey(month)
        this[key] = storeJson.encodeToString(f(this[key]?.let { storeJson.decodeFromString<Month>(it) } ?: Month()))
    }

    private fun Preferences.totals(): Totals = this[totalsKey]?.let { storeJson.decodeFromString<Totals>(it) } ?: Totals()

    private fun Preferences.deleted(): Deleted = this[deletedKey]?.let { storeJson.decodeFromString<Deleted>(it) } ?: Deleted()

    private val totalsKey = stringPreferencesKey("${prefix}totals")
    private val deletedKey = stringPreferencesKey("${prefix}deleted")
    private val readAt = longPreferencesKey("${prefix}read_at")

    private companion object {
        const val MONTH = "m."
        val HEALTH = booleanPreferencesKey("health")
    }
}
