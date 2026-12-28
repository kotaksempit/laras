package com.kotaksempit.laras.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.kotaksempit.laras.protocol.StepRecord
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
import java.time.LocalDate
import java.time.ZoneId

class StepStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val kl = ZoneId.of("Asia/Kuala_Lumpur")
    private val noon = Instant.parse("2026-12-22T04:00:00Z") // 12:00 local
    private val date = LocalDate.parse("2026-12-22")

    private fun TestScope.dataStore(): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "steps.preferences_pb") }

    private fun at(time: String) = Instant.parse(time).epochSecond / 3600

    private suspend fun StepStore.save(total: Int?, vararg hours: Pair<Long, Int>, time: Instant = noon) =
        save(StepRecord(time, total, null, mapOf(*hours), emptyMap()), time, kl)

    @Test fun savedDataSurvivesReopening() = runTest {
        val ds = dataStore()
        val time = Instant.parse("2026-12-01T02:10:00Z")
        val hours = mapOf(at("2026-11-30T23:00:00Z") to 5, at("2026-12-01T01:00:00Z") to 7)
        StepStore(ds).save(StepRecord(time, 12, 3, hours, hours), time, kl)
        StepStore(ds).setHealth(true)
        val data = StepStore(ds).data.first()
        assertEquals(StepData(hours, mapOf(LocalDate.parse("2026-12-01") to 12), emptyMap(), time.toEpochMilli(), true), data)
        val names = ds.data.first().asMap().keys.map { it.name }
        assertTrue(names.toString(), names.containsAll(listOf("m.2026-11", "m.2026-12")))
    }

    @Test fun startsEmpty() = runTest { assertEquals(StepData(), StepStore(dataStore()).data.first()) }

    @Test fun repeatedHourKeepsTheLarger() = runTest {
        val store = StepStore(dataStore())
        val hour = at("2026-12-22T03:00:00Z")
        val seen = listOf(100, 80, 120).map { store.save(null, hour to it); store.data.first().hours[hour] }
        assertEquals(listOf(100, 100, 120), seen)
        store.save(null)
        assertEquals(120, store.data.first().hours[hour])
    }

    @Test fun totalOnlyGrowsWithinADay() = runTest {
        val store = StepStore(dataStore())
        listOf(404, null, 300).forEachIndexed { i, n -> store.save(n, time = noon.plusSeconds(60L * i)) }
        val data = store.data.first()
        assertEquals(mapOf(date to 404), data.totals)
        assertEquals(noon.plusSeconds(120).toEpochMilli(), data.readAtMs)
    }

    @Test fun damagedMonthIsNotOverwritten() = runTest {
        val ds = dataStore()
        val key = stringPreferencesKey("m.2026-12")
        ds.edit { it[key] = "{" }
        val store = StepStore(ds)
        assertTrue(runCatching { store.save(5, at("2026-12-22T03:00:00Z") to 5) }.isFailure)
        assertEquals("{", ds.data.first()[key])
        assertEquals(StepData(), store.data.first())
    }

    @Test fun readAfterMidnight() = runTest {
        val store = StepStore(dataStore())
        val evening = Instant.parse("2026-12-22T14:05:00Z") // 22:05 local
        store.save(5000, at("2026-12-22T13:00:00Z") to 4600, time = evening)
        store.save(
            15, at("2026-12-22T15:00:00Z") to 500, at("2026-12-22T14:00:00Z") to 300,
            time = Instant.parse("2026-12-22T16:20:00Z"), // 00:20 local
        )
        val days = stepDays(store.data.first(), date.plusDays(1), kl)
        assertEquals(listOf(15, 5400), days.map { it.total })
        assertEquals(listOf(500, 300), listOf(days[1].hours[23], days[1].hours[22]))
    }

    @Test fun sentHoursAreRemembered() = runTest {
        val store = StepStore(dataStore())
        val hour = at("2026-12-22T03:00:00Z")
        store.save(null, hour to 100)
        store.markSent(mapOf(hour to 100))
        store.save(null, hour to 120)
        val data = store.data.first()
        assertEquals(mapOf(hour to 100), data.sent)
        assertEquals(mapOf(hour to 120), data.hours)
    }

    /** From the last hour of the day before to the first of the day after, in local time. */
    private val around = listOf("2026-12-21T15:00:00Z", "2026-12-21T16:00:00Z", "2026-12-22T15:00:00Z", "2026-12-22T16:00:00Z").map(::at)

    @Test fun deletedDayIsGoneAndTheOthersStay() = runTest {
        val ds = dataStore()
        val store = StepStore(ds)
        val hours = around.associateWith { 10 }
        store.save(StepRecord(noon, 20, 3, hours, hours), noon, kl)
        store.save(15, time = noon.plusSeconds(86_400))
        store.markSent(hours)
        store.delete(date, kl)
        val data = store.data.first()
        val left = mapOf(around[0] to 10, around[3] to 10)
        assertEquals(left, data.hours)
        assertEquals(left, data.sent)
        assertEquals(mapOf(date.plusDays(1) to 15), data.totals)
        assertEquals(listOf(date.plusDays(1), date.minusDays(1)), stepDays(data, date.plusDays(1), kl).map { it.date })
        val stored = ds.data.first().asMap().values.joinToString()
        assertEquals(stored, 6, Regex("\"\\d{6}\":10").findAll(stored).count()) // two hours each of steps, calories and sent
    }

    @Test fun deletedDayDoesNotComeBack() = runTest {
        val store = StepStore(dataStore())
        store.save(20, around[1] to 10)
        store.delete(date, kl)
        store.save(25, *around.map { it to 12 }.toTypedArray()) // the watch sends it once more
        store.markSent(mapOf(around[1] to 10)) // was on its way out
        val data = store.data.first()
        assertEquals(mapOf(around[0] to 12, around[3] to 12), data.hours)
        assertEquals(emptyMap<LocalDate, Int>(), data.totals)
        assertEquals(emptyMap<Long, Int>(), data.sent)
    }

    @Test fun deletedDayAcrossTwoMonths() = runTest { // 1 December in Kuala Lumpur begins on 30 November in UTC
        val store = StepStore(dataStore())
        store.save(null, at("2026-11-30T15:00:00Z") to 1, at("2026-11-30T16:00:00Z") to 2, at("2026-12-01T15:00:00Z") to 3)
        store.delete(LocalDate.parse("2026-12-01"), kl)
        assertEquals(mapOf(at("2026-11-30T15:00:00Z") to 1), store.data.first().hours)
    }

    @Test fun deletedDayInAZoneWithHalfHours() = runTest { // hours belong to the day they begin in, as in the list
        val india = ZoneId.of("Asia/Kolkata")
        val store = StepStore(dataStore())
        store.save(null, at("2026-12-21T18:00:00Z") to 1, at("2026-12-21T19:00:00Z") to 2, at("2026-12-22T18:00:00Z") to 3, at("2026-12-22T19:00:00Z") to 4)
        store.delete(date, india)
        assertEquals(mapOf(at("2026-12-21T18:00:00Z") to 1, at("2026-12-22T19:00:00Z") to 4), store.data.first().hours)
    }

    @Test fun watchesKeepTheirStepsApart() = runTest {
        val ds = dataStore()
        val first = StepStore(ds)
        val second = StepStore(ds, "GBX_100-2/")
        val hour = at("2026-12-22T03:00:00Z")
        first.save(500, hour to 100)
        second.save(70, hour to 60, time = noon.plusSeconds(60))
        assertEquals(StepData(mapOf(hour to 100), mapOf(date to 500), emptyMap(), noon.toEpochMilli()), first.data.first())
        assertEquals(StepData(mapOf(hour to 60), mapOf(date to 70), emptyMap(), noon.toEpochMilli() + 60_000), second.data.first())
        second.markSent(mapOf(hour to 60))
        second.delete(date, kl)
        assertEquals(StepData(readAtMs = noon.toEpochMilli() + 60_000), second.data.first())
        assertEquals(mapOf(hour to 100), first.data.first().hours)
        first.save(501, hour to 101)
        assertEquals("deleted on the other only", 101, first.data.first().hours[hour])
    }
}
