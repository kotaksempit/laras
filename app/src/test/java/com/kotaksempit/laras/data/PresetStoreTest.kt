package com.kotaksempit.laras.data

import com.kotaksempit.laras.MTG
import com.kotaksempit.laras.GBX2
import com.kotaksempit.laras.GBX
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.kotaksempit.laras.protocol.TimerSet
import com.kotaksempit.laras.protocol.WatchTimer
import com.kotaksempit.laras.protocol.asSent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PresetStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun TestScope.dataStore(): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "timers.preferences_pb") }

    private fun preset(id: String, seconds: Int = 180, name: String = id) =
        Preset(id, name, TimerSet(listOf(WatchTimer("run", seconds), WatchTimer("", 120)), 5))

    private val a = preset("a")
    private val b = preset("b", 60)

    @Test fun savesChangesAndDeletes() = runTest {
        val store = PresetStore(dataStore())
        store.save(a)
        store.save(b)
        store.save(a.copy(name = "new"))
        assertEquals(listOf(a.copy(name = "new"), b), store.presets.first().list) // in its old place
        store.delete("a")
        assertEquals(listOf(b), store.presets.first().list)
    }

    @Test fun sameNameTwiceIsFine() = runTest {
        val store = PresetStore(dataStore())
        store.save(preset("a", name = "x"))
        store.save(preset("b", name = "x"))
        assertEquals(2, store.presets.first().list.size)
    }

    @Test fun survivesARestart() = runTest {
        val ds = dataStore()
        PresetStore(ds).save(a)
        PresetStore(ds).sent(GBX, a)
        assertEquals(Presets(listOf(a), "a", a.set.asSent()), PresetStore(ds).presets.first())
    }

    @Test fun damagedFileIsEmpty() = runTest {
        val ds = dataStore()
        ds.edit { it[stringPreferencesKey("presets")] = "{nonsense" }
        assertEquals(Presets(), PresetStore(ds).presets.first())
        PresetStore(ds).save(a)
        assertEquals(listOf(a), PresetStore(ds).presets.first().list)
    }

    private val sentA = Presets(listOf(a, b), "a", a.set.asSent())

    @Test fun neverRead() = assertEquals(OnWatch.Unknown, onWatch(null, sentA))
    @Test fun noTimers() = assertEquals(OnWatch.Empty, onWatch(TimerSet(emptyList()), sentA))
    @Test fun equalToAPreset() = assertEquals(OnWatch.Is(b), onWatch(b.set.asSent(), sentA))
    @Test fun equalToTwoIsTheSentOne() {
        val twin = a.copy(id = "twin")
        assertEquals(OnWatch.Is(twin), onWatch(a.set.asSent(), Presets(listOf(a, twin), "twin", a.set.asSent())))
    }

    @Test fun changedSinceItWasSent() {
        val edited = preset("a", 200)
        assertEquals(OnWatch.Older(edited), onWatch(a.set.asSent(), Presets(listOf(edited, b), "a", a.set.asSent())))
    }

    @Test fun setByHand() {
        val byHand = TimerSet(listOf(WatchTimer("WORKOUT_1", 600)))
        assertEquals(OnWatch.Other(byHand), onWatch(byHand, sentA))
        assertEquals(OnWatch.Other(byHand), onWatch(byHand, Presets()))
    }

    @Test fun sentPresetDeleted() =
        assertEquals(OnWatch.Other(a.set.asSent()), onWatch(a.set.asSent(), Presets(listOf(b), "a", a.set.asSent())))

    @Test fun nameOfTheOneWaiting() {
        val twin = a.copy(id = "twin", name = "twin")
        assertEquals(twin, Presets(listOf(a, twin), "twin").holding(a.set.asSent()))
        assertEquals(b, Presets(listOf(a, b), "a").holding(b.set.asSent()))
        assertEquals(null, Presets(listOf(a)).holding(b.set.asSent()))
    }

    @Test fun whatWasSentIsKeptPerWatch() = runTest {
        val store = PresetStore(dataStore())
        store.save(a)
        store.save(b)
        store.sent(GBX, a)
        store.sent(GBX2, b)
        val all = store.presets.first()
        assertEquals(listOf("a", "b", null), listOf(GBX, GBX2, MTG).map { all.on(it).sentId })
        assertEquals(b.set.asSent(), all.on(GBX2).sentSet)
        store.save(a.copy(name = "new"))
        assertEquals("b", store.presets.first().on(GBX2).sentId)
    }

    @Test fun sentFromBeforeBelongsToTheFirst() = runTest {
        val ds = dataStore()
        ds.edit { it[stringPreferencesKey("presets")] = """{"list":[],"sentId":"a"}""" }
        val all = PresetStore(ds).presets.first()
        assertEquals("a", all.on(GBX).sentId)
        assertEquals(null, all.on(GBX2).sentId)
    }
}
