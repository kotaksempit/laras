package com.kotaksempit.laras.data

import com.kotaksempit.laras.protocol.Alarm
import com.kotaksempit.laras.protocol.Setting
import com.kotaksempit.laras.protocol.TimerSet
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelsTest {
    @Test fun appendCappedDropsOldest() {
        val list = (1..50).toList()
        val out = appendCapped(list, 51)
        assertEquals(50, out.size)
        assertEquals(2, out.first())
        assertEquals(51, out.last())
        assertEquals(listOf(1, 2), appendCapped(listOf(1), 2))
    }

    @Test fun pendingIsEmpty() {
        assertTrue(PendingEdits().isEmpty)
        assertFalse(PendingEdits(wtCity = 1).isEmpty)
        assertFalse(PendingEdits(autoAdjust = false).isEmpty)
        assertFalse(PendingEdits(alarms = emptyList()).isEmpty)
    }

    @Test fun settingsRoundTripAndOldDataLoads() {
        val p = PendingEdits(settings = mapOf(Setting.STEP_GOAL to 9000))
        assertFalse(p.isEmpty)
        assertEquals(p, storeJson.decodeFromString<PendingEdits>(storeJson.encodeToString(p)))
        assertEquals(PendingEdits(wtCity = 1), storeJson.decodeFromString<PendingEdits>("""{"wtCity":1}"""))
        assertEquals(WatchSnapshot(wtCity = 1), storeJson.decodeFromString<WatchSnapshot>("""{"wtCity":1}"""))
    }

    /** Stored before the app knew about snooze: not known, rather than off. */
    @Test fun alarmsStoredEarlierHaveNoSnooze() {
        val old = storeJson.decodeFromString<AlarmDto>("""{"enabled":true,"oneTime":false,"hour":5,"minute":30}""")
        assertEquals(Alarm(true, false, 5, 30, snooze = null), old.toAlarm())
        val on = Alarm(true, false, 5, 30, snooze = true)
        assertEquals(on, storeJson.decodeFromString<AlarmDto>(storeJson.encodeToString(on.toDto())).toAlarm())
    }

    @Test fun alarmDtoRoundTrip() {
        val a = Alarm(true, true, 6, 45)
        assertEquals(a, a.toDto().toAlarm())
    }

    @Test fun snapshotJsonRoundTrip() {
        val s = WatchSnapshot(
            lastSyncEpochMs = 1_793_000_000_000, lastResult = "synced",
            alarms = listOf(Alarm(true, false, 7, 0).toDto()), wtCity = 160, autoAdjust = true, needsRepair = false,
        )
        assertEquals(s, Json.decodeFromString<WatchSnapshot>(Json.encodeToString(s)))
        val e = SyncLogEntry(1L, 3, "synced")
        assertEquals(e, Json.decodeFromString<SyncLogEntry>(Json.encodeToString(e)))
    }

    @Test fun unknownJsonFieldsIgnored() {
        assertEquals(WatchSnapshot(wtCity = 5), storeJson.decodeFromString<WatchSnapshot>("""{"wtCity":5,"later":1}"""))
    }

    @Test fun timersAreOptional() {
        assertNull(storeJson.decodeFromString<WatchSnapshot>("""{"wtCity":5}""").timers)
        assertNull(storeJson.decodeFromString<PendingEdits>("""{"wtCity":5}""").timers)
        assertFalse(PendingEdits(timers = TimerSet(emptyList())).isEmpty)
    }
}
