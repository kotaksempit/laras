package com.kotaksempit.laras.data

import com.kotaksempit.laras.protocol.Alarm
import com.kotaksempit.laras.protocol.BodyUnits
import com.kotaksempit.laras.protocol.Profile
import com.kotaksempit.laras.protocol.Setting
import com.kotaksempit.laras.protocol.TideSetting
import com.kotaksempit.laras.protocol.TimerSet
import com.kotaksempit.laras.protocol.ZoneEdits
import com.kotaksempit.laras.protocol.Zones
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** JSON used for everything the store persists; tolerant of fields added later. */
val storeJson = Json { ignoreUnknownKeys = true }

@Serializable
data class AlarmDto(val enabled: Boolean, val oneTime: Boolean, val hour: Int, val minute: Int, val snooze: Boolean? = null) {
    fun toAlarm() = Alarm(enabled, oneTime, hour, minute, snooze)
}

fun Alarm.toDto() = AlarmDto(enabled, oneTime, hour, minute, snooze)

/** Edits made while the watch was away, applied on the next connection. */
@Serializable
data class PendingEdits(
    val alarms: List<AlarmDto>? = null,
    /** Which of [alarms] were changed here; the others are as last seen and not sent. Null: all, from an older version. */
    val alarmsChanged: Set<Int>? = null,
    val wtCity: Int? = null,
    val autoAdjust: Boolean? = null,
    val timers: TimerSet? = null,
    /** Number of a tide port. */
    val tide: Int? = null,
    val settings: Map<Setting, Int> = emptyMap(),
    val zones: ZoneEdits = ZoneEdits(),
) {
    val isEmpty: Boolean get() = this == PendingEdits()

    /** [alarmsChanged] once alarm [index] is changed as well. */
    fun alarmsChangedWith(index: Int): Set<Int>? = if (alarms == null) setOf(index) else alarmsChanged?.plus(index)
}

/** What we last learned from the watch. */
@Serializable
data class WatchSnapshot(
    val lastSyncEpochMs: Long? = null,
    val lastResult: String? = null,
    val alarms: List<AlarmDto> = emptyList(),
    /** When [alarms] were last seen on the watch; null if stored by an older version. */
    val alarmsAtMs: Long? = null,
    val wtCity: Int? = null,
    val autoAdjust: Boolean? = null,
    val needsRepair: Boolean = false,
    /** Null until read. */
    val timers: TimerSet? = null,
    /** Null until read. */
    val tide: TideSetting? = null,
    /** About the wearer, as last seen on this watch; tells what was changed there since. */
    val profile: Profile? = null,
    /** What we wrote since, until the watch is seen to hold it. */
    val profileSent: Profile? = null,
    /** Units this watch is still to get, as it was paired after they were chosen. */
    val unitsDue: BodyUnits? = null,
    /** Those read so far. */
    val settings: Map<Setting, Int> = emptyMap(),
    /** Of a watch with two dials, as last written to it; [wtCity] is the same world city, or the one it is to get. */
    val zones: Zones? = null,
    /** Level of the battery, for the scale of the model. The last one that made sense. */
    val battery: Int? = null,
    /** Its hands were being put right when the connection was lost; they are to go back with the next. */
    val handsOut: Boolean = false,
)

@Serializable
data class SyncLogEntry(val epochMs: Long, val reason: Int, val result: String)

/** Appends [item], dropping the oldest entries so at most [max] remain. */
fun <T> appendCapped(list: List<T>, item: T, max: Int = 50): List<T> = (list + item).takeLast(max)
