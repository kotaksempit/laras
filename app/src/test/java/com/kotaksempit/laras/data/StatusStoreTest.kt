package com.kotaksempit.laras.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.kotaksempit.laras.protocol.StatusLog
import com.kotaksempit.laras.protocol.StatusWindow
import com.kotaksempit.laras.protocol.WatchModel
import com.kotaksempit.laras.protocol.parseStatusLog
import com.kotaksempit.laras.protocol.statusLog
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.time.ZoneId

class StatusStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val kl = ZoneId.of("Asia/Kuala_Lumpur")
    private val now = Instant.parse("2026-12-01T09:00:00Z")
    private val scale = WatchModel.MTG_B4000.battery!!

    private fun TestScope.dataStore(): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "status.preferences_pb") }

    @Test fun keepsBothMonths() = runTest {
        val ds = dataStore()
        val log = parseStatusLog(statusLog(5 to 18, 23 * 14 + 5 to 17, 392 to 3, 409 to 12), now)
        StatusStore(ds).save(log, now)
        assertEquals(StatusData(log.slots, log.windows, now.toEpochMilli()), StatusStore(ds).data.first())
        assertTrue(ds.data.first().asMap().keys.map { it.name }.containsAll(listOf("m.2026-11", "m.2026-12")))
    }

    @Test fun anEmptiedLogTakesNothingAway() = runTest {
        val store = StatusStore(dataStore())
        val log = parseStatusLog(statusLog(5 to 18, 356 to 18, 374 to 30, 392 to 3), now)
        store.save(log, now)
        store.save(parseStatusLog(statusLog(), now.plusSeconds(60)), now.plusSeconds(60))
        assertEquals(StatusData(log.slots, log.windows, now.toEpochMilli() + 60_000), store.data.first())
        store.save(parseStatusLog(statusLog(1 to 0x60, 356 to 17), now), now) // the rest of the same hours
        val data = store.data.first()
        assertEquals(listOf(18, 0x60), data.slots.values.single().let { listOf(it.battery, it.bytes[1]) })
        assertEquals(StatusWindow(17, 30, 3), data.windows.values.single())
    }

    @Test fun damagedMonthIsNotOverwritten() = runTest {
        val ds = dataStore()
        val key = stringPreferencesKey("m.2026-12")
        ds.edit { it[key] = "{" }
        val store = StatusStore(ds)
        assertTrue(runCatching { store.save(parseStatusLog(statusLog(5 to 18), now), now) }.isFailure)
        assertEquals("{", ds.data.first()[key])
        assertEquals(StatusData(), store.data.first())
    }

    @Test fun watchesAreApart() = runTest {
        val ds = dataStore()
        StatusStore(ds, "MTG_B4000-2/").save(parseStatusLog(statusLog(5 to 18), now), now)
        assertEquals(StatusData(), StatusStore(ds).data.first())
    }

    @Test fun checksOnceADayAndWhenAsked() = runTest {
        val store = StatusStore(dataStore())
        suspend fun checks() = store.data.first().checks.size
        store.check(now, kl, scale, always = true)
        assertEquals("too early", 0, checks())
        store.save(StatusLog(emptyMap(), statusHistory(now, kl, days = 40)), now)
        store.check(now, kl, scale, always = false)
        store.check(now.plusSeconds(3600), kl, scale, always = false)
        assertEquals(1, checks())
        store.check(now.plusSeconds(7200), kl, scale, always = true)
        assertEquals(2, checks())
        store.save(parseStatusLog(statusLog(11 to 7), now), now)
        store.check(now.plusSeconds(7300), kl, scale, always = false)
        assertEquals("something else was found", 3, checks())
        store.check(now.plusSeconds(86_400), kl, scale, always = false)
        assertEquals(4, checks())
        repeat(110) { store.check(now.plusSeconds(90_000L + it), kl, scale, always = true) }
        val all = store.data.first().checks
        assertEquals(100, all.size)
        assertEquals(now.plusSeconds(90_109).toEpochMilli(), all.last().atMs)
    }
}
