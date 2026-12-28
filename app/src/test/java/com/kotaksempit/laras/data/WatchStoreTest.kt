package com.kotaksempit.laras.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.kotaksempit.laras.GBX
import com.kotaksempit.laras.GBX2
import com.kotaksempit.laras.MTG
import com.kotaksempit.laras.protocol.WatchModel
import com.kotaksempit.laras.protocol.WatchModel.GBX_100
import com.kotaksempit.laras.protocol.WatchModel.MTG_B4000
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import com.kotaksempit.laras.protocol.BodyUnits
import com.kotaksempit.laras.protocol.Profile
import com.kotaksempit.laras.protocol.Setting
import com.kotaksempit.laras.protocol.personOf
import com.kotaksempit.laras.protocol.units
import com.kotaksempit.laras.protocol.withPounds
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WatchStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun TestScope.dataStore(): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "watch.preferences_pb") }

    private val snapshot = WatchSnapshot(lastSyncEpochMs = 5, lastResult = "synced", wtCity = 160)
    private val pending = PendingEdits(alarms = listOf(AlarmDto(true, false, 6, 45)))
    private val log = listOf(SyncLogEntry(5, 1, "synced"))
    private val oldKeys = listOf("device", "association", "snapshot", "pending", "log")

    @Test fun migratesSingleWatchData() = runTest {
        val ds = dataStore()
        ds.edit {
            it[stringPreferencesKey("device")] = "AA:BB"
            it[intPreferencesKey("association")] = 7
            it[stringPreferencesKey("snapshot")] = storeJson.encodeToString(snapshot)
            it[stringPreferencesKey("pending")] = storeJson.encodeToString(pending)
            it[stringPreferencesKey("log")] = storeJson.encodeToString(log)
            it[stringPreferencesKey("app_id")] = "0102030405060708090a"
        }
        val store = WatchStore(ds)
        store.migrate()
        store.migrate()
        assertEquals(WatchRecord(MTG, "AA:BB", 7, snapshot, pending, log), store.record(MTG))
        assertEquals(MTG, store.selected.first())
        assertArrayEquals(ByteArray(10) { (it + 1).toByte() }, store.appId())
        val names = ds.data.first().asMap().keys.map { it.name }
        assertTrue(oldKeys.none { it in names })
    }

    @Test fun freshInstallHasNoWatches() = runTest {
        val store = WatchStore(dataStore())
        store.migrate()
        assertEquals(emptyList<WatchRecord>(), store.watches.first())
        assertEquals(null, store.selected.first())
    }

    @Test fun unpairedOldLogIsDropped() = runTest {
        val ds = dataStore()
        ds.edit { it[stringPreferencesKey("log")] = storeJson.encodeToString(log) }
        WatchStore(ds).migrate()
        assertFalse(ds.data.first().asMap().keys.any { it.name.endsWith("log") })
    }

    @Test fun editsStayWithTheirWatch() = runTest {
        val store = WatchStore(dataStore())
        store.setDevice(MTG, "AA", 1)
        store.setDevice(GBX, "BB", 2)
        store.updatePending(GBX) { it.copy(wtCity = 281) }
        assertTrue(store.record(MTG)!!.pending.isEmpty)
        assertEquals(281, store.record(GBX)!!.pending.wtCity)
        assertEquals(listOf(MTG_B4000, GBX_100), store.watches.first().map { it.model })
    }

    @Test fun clearWatchLeavesTheOther() = runTest {
        val store = WatchStore(dataStore())
        store.setDevice(MTG, "AA", 1)
        store.updateSnapshot(MTG) { snapshot }
        store.appendLog(MTG, log[0])
        store.setDevice(GBX, "BB", 2)
        store.select(GBX)
        val before = store.record(MTG)
        store.clearWatch(GBX)
        assertEquals(before, store.record(MTG))
        assertEquals(null, store.record(GBX))
        assertEquals(MTG, store.selected.first())
    }

    @Test fun looksArePersisted() = runTest {
        val ds = dataStore()
        val store = WatchStore(ds)
        assertFalse("black at first", store.gray.first())
        assertEquals(0, store.runScreen.first())
        store.setGray(true)
        store.setRunScreen(2)
        assertTrue(WatchStore(ds).gray.first())
        assertEquals(2, WatchStore(ds).runScreen.first())
        store.setGray(false)
        assertFalse(store.gray.first())
    }

    @Test fun selectionPersists() = runTest {
        val ds = dataStore()
        val store = WatchStore(ds)
        store.setDevice(MTG, "AA", 1)
        store.setDevice(GBX, "BB", 2)
        store.select(GBX)
        assertEquals(GBX, WatchStore(ds).selected.first())
    }

    private suspend fun WatchStore.pair(model: WatchModel, address: String): WatchId = enter(model, address).also { setDevice(it, address, 1) }
    private suspend fun WatchStore.names() = watches.first().map { it.name }

    @Test fun secondOfAModelGetsItsOwnId() = runTest {
        val store = WatchStore(dataStore())
        assertEquals(GBX, store.pair(GBX_100, "AA"))
        assertEquals(GBX2, store.pair(GBX_100, "BB"))
        assertEquals(MTG, store.pair(MTG_B4000, "CC"))
        assertEquals(listOf(GBX, GBX2, MTG), store.watches.first().map { it.id })
        assertEquals(GBX2, store.at("BB"))
        assertEquals(null, store.at("DD"))
    }

    @Test fun sameAddressSameId() = runTest {
        val store = WatchStore(dataStore())
        store.pair(GBX_100, "AA:01")
        store.pair(GBX_100, "BB:02")
        assertEquals(GBX2, store.pair(GBX_100, "bb:02"))
        store.clearWatch(GBX2)
        store.clearWatch(GBX)
        assertEquals(emptyList<WatchRecord>(), store.watches.first())
        assertEquals(GBX2, store.at("BB:02"))
        assertEquals(GBX2, store.pair(GBX_100, "BB:02"))
        assertEquals(setOf(GBX, GBX2, MTG), store.known.first().toSet())
    }

    /** Steps and runs may be there from a watch that was forgotten before the app kept addresses. */
    @Test fun firstIdIsFreeUntilItsAddressIsKnown() = runTest {
        assertEquals(GBX, WatchStore(dataStore()).pair(GBX_100, "AA"))
    }

    @Test fun watchPairedBeforeKeepsItsId() = runTest {
        val ds = dataStore()
        ds.edit { it[stringPreferencesKey("GBX_100.device")] = "AA" }
        val store = WatchStore(ds)
        store.migrate()
        assertEquals("GBX-100", store.record(GBX)!!.name)
        assertEquals(GBX2, store.enter(GBX_100, "BB"))
        assertEquals(GBX, store.enter(GBX_100, "AA"))
    }

    @Test fun watchForgottenRightAfterTheUpdateIsRemembered() = runTest {
        val ds = dataStore()
        ds.edit { it[stringPreferencesKey("GBX_100.device")] = "AA" }
        val store = WatchStore(ds)
        store.clearWatch(GBX)
        assertEquals(GBX2, store.enter(GBX_100, "BB"))
        assertEquals(GBX, store.enter(GBX_100, "AA"))
    }

    @Test fun namesAreNumbered() = runTest {
        val store = WatchStore(dataStore())
        store.pair(GBX_100, "AA")
        store.pair(GBX_100, "BB")
        store.pair(GBX_100, "CC")
        assertEquals(listOf("GBX-100", "GBX-100 2", "GBX-100 3"), store.names())
        store.clearWatch(GBX)
        assertEquals("others keep theirs", listOf("GBX-100 2", "GBX-100 3"), store.names())
        store.pair(GBX_100, "DD")
        assertEquals("GBX-100", store.record(WatchId(GBX_100, 4))!!.name)
        store.pair(GBX_100, "AA")
        assertEquals("its own is taken", "GBX-100 4", store.record(GBX)!!.name)
    }

    @Test fun nameStaysWhenForgotten() = runTest {
        val store = WatchStore(dataStore())
        store.pair(GBX_100, "AA")
        store.rename(GBX, " black ")
        store.clearWatch(GBX)
        store.pair(GBX_100, "BB")
        store.pair(GBX_100, "AA")
        assertEquals(setOf("GBX-100", "black"), store.names().toSet())
        assertEquals("black", store.record(GBX)!!.name)
    }

    @Test fun renamedAndBack() = runTest {
        val store = WatchStore(dataStore())
        store.pair(GBX_100, "AA")
        store.pair(GBX_100, "BB")
        store.rename(GBX2, "0123456789abcdef")
        assertEquals("0123456789abcde", store.record(GBX2)!!.name)
        store.rename(GBX2, "  ")
        assertEquals("GBX-100 2", store.record(GBX2)!!.name)
        assertEquals("GBX-100", store.record(GBX)!!.name)
    }

    @Test fun listInTheOrderAdded() = runTest {
        val ds = dataStore()
        ds.edit {
            it[stringPreferencesKey("GBX_100.device")] = "AA"
            it[stringPreferencesKey("MTG_B4000.device")] = "BB"
        }
        val store = WatchStore(ds)
        store.migrate()
        store.pair(GBX_100, "CC")
        assertEquals("as before the update, then new ones", listOf(MTG, GBX, GBX2), store.watches.first().map { it.id })
        store.clearWatch(MTG)
        store.pair(MTG_B4000, "BB")
        assertEquals(listOf(GBX, GBX2, MTG), store.watches.first().map { it.id })
        store.pair(GBX_100, "AA")
        assertEquals("pairing again moves nothing", listOf(GBX, GBX2, MTG), store.watches.first().map { it.id })
    }

    @Test fun welcomeUntilItWasSeen() = runTest {
        val store = WatchStore(dataStore())
        assertTrue(store.welcomeDue.first())
        store.welcomed()
        assertFalse(store.welcomeDue.first())
    }

    @Test fun noWelcomeForSomeoneWhoHadAWatch() = runTest {
        val store = WatchStore(dataStore())
        store.pair(MTG_B4000, "AA")
        assertFalse(store.welcomeDue.first())
        store.clearWatch(MTG)
        assertFalse(store.welcomeDue.first())
    }

    @Test fun ownerIsAskedOnceAndForAWatchThatUsesIt() = runTest {
        val store = WatchStore(dataStore())
        store.askAbout(store.enter(MTG_B4000, "AA"))
        store.pair(MTG_B4000, "AA")
        assertNull(store.aboutDue.first())
        store.askAbout(store.enter(GBX_100, "BB"))
        assertNull("not paired yet", store.aboutDue.first())
        store.pair(GBX_100, "BB")
        assertEquals(GBX, store.aboutDue.first())
        store.mergePerson(GBX, known)
        assertEquals("the watch has told, the owner has not", GBX, store.aboutDue.first())
        store.askedAbout()
        assertNull(store.aboutDue.first())
        store.askAbout(store.enter(GBX_100, "CC"))
        store.pair(GBX_100, "CC")
        assertNull("known by now", store.aboutDue.first())
    }

    @Test fun tellingAnswersTheQuestion() = runTest {
        val store = WatchStore(dataStore())
        store.askAbout(store.enter(GBX_100, "BB"))
        store.pair(GBX_100, "BB")
        store.tell(GBX, null, emptyMap()) { personOf(known) }
        assertNull(store.aboutDue.first())
        assertEquals(personOf(known), store.person.first())
        assertNull("units as they are", store.record(GBX)!!.snapshot.unitsDue)
    }

    @Test fun nothingIsAskedAboutAForgottenWatch() = runTest {
        val store = WatchStore(dataStore())
        store.askAbout(store.enter(GBX_100, "BB"))
        store.pair(GBX_100, "BB")
        store.clearWatch(GBX)
        store.pair(GBX_100, "BB")
        assertNull(store.aboutDue.first())
    }

    private val known = Profile(female = false, rightWrist = false, feet = false, pounds = false, joules = false, height = 123, weight = 45, year = 1901, month = 2, day = 3)

    private suspend fun TestScope.two(): WatchStore = WatchStore(dataStore()).also {
        it.pair(MTG_B4000, "AA")
        it.pair(GBX_100, "BB")
        it.pair(GBX_100, "CC")
        val held = mapOf(Setting.HOUR_24 to 0, Setting.STEP_GOAL to 10_000, Setting.AUTO_LIGHT to 0)
        listOf(GBX, GBX2).forEach { id -> it.takeSettings(id, held) }
        it.updatePending(GBX2) { PendingEdits() } // both hold the same, and nothing waits
    }

    private suspend fun WatchStore.waiting(id: WatchId) = record(id)!!.pending.settings
    private suspend fun WatchStore.choose(id: WatchId, s: Setting, value: Int) = chooseSettings(id) { mapOf(s to value) }

    @Test fun whatIsAboutTheOwnerGoesToAllWatches() = runTest {
        val store = two()
        store.choose(GBX, Setting.HOUR_24, 1)
        store.choose(GBX, Setting.AUTO_LIGHT, 1)
        assertEquals(mapOf(Setting.HOUR_24 to 1, Setting.AUTO_LIGHT to 1), store.waiting(GBX))
        assertEquals(mapOf(Setting.HOUR_24 to 1), store.waiting(GBX2))
        assertTrue("it has no such settings", store.record(MTG)!!.pending.isEmpty)
        assertEquals("also for the next watch", 1, store.settings.first()[Setting.HOUR_24])
    }

    @Test fun whatWasChangedOnOneWatchGoesToTheOthers() = runTest {
        val store = two()
        store.takeSettings(GBX2, mapOf(Setting.STEP_GOAL to 8000, Setting.AUTO_LIGHT to 1))
        assertEquals(mapOf(Setting.STEP_GOAL to 8000), store.waiting(GBX))
        assertEquals(emptyMap<Setting, Int>(), store.waiting(GBX2))
    }

    @Test fun settingsOfTheMtgAreNotForOtherWatches() = runTest {
        val store = two()
        store.takeSettings(MTG, mapOf(Setting.BUTTON_SOUND to 0))
        assertEquals(mapOf(Setting.BUTTON_SOUND to 0), store.record(MTG)!!.snapshot.settings)
        store.choose(MTG, Setting.BUTTON_SOUND, 1)
        store.clearWatch(MTG)
        assertFalse(Setting.BUTTON_SOUND in store.settings.first())
    }

    @Test fun nothingWaitsForAWatchThatHasItAlready() = runTest {
        val store = two()
        store.takeSettings(GBX, mapOf(Setting.HOUR_24 to 1))
        store.updatePending(GBX2) { PendingEdits() } // sent
        store.takeSettings(GBX2, mapOf(Setting.HOUR_24 to 1))
        store.choose(GBX, Setting.HOUR_24, 1)
        assertEquals(emptyMap<Setting, Int>(), store.waiting(GBX2))
    }

    /** The first watch is just taking 8000 when 9000 is chosen on the other. */
    @Test fun olderChoiceThatArrivesLateDoesNotComeBack() = runTest {
        val store = two()
        store.choose(GBX, Setting.STEP_GOAL, 8000)
        store.choose(GBX2, Setting.STEP_GOAL, 9000)
        store.takeSettings(GBX, mapOf(Setting.STEP_GOAL to 8000))
        assertEquals(9000, store.settings.first()[Setting.STEP_GOAL])
        assertEquals(mapOf(Setting.STEP_GOAL to 9000), store.waiting(GBX))
        assertEquals(mapOf(Setting.STEP_GOAL to 9000), store.waiting(GBX2))
    }

    @Test fun unitsGoToAllWatches() = runTest {
        val store = two()
        val metric = known.units
        val feet = metric.copy(feet = true)
        listOf(GBX, GBX2).forEach { id ->
            store.mergePerson(id, known)
            store.updateSnapshot(id) { it.copy(profile = known, profileSent = null) }
        }
        store.chooseUnits(GBX, feet)
        assertEquals(feet, store.units.first())
        assertNull("it holds them", store.record(GBX)!!.snapshot.unitsDue)
        assertEquals(feet, store.record(GBX2)!!.snapshot.unitsDue)
        assertTrue(store.mergePerson(GBX2, known)!!.feet)
        assertEquals("what it held until now is not news", feet, store.units.first())
    }

    @Test fun unitsChangedOnOneWatchGoToTheOthers() = runTest {
        val store = two()
        listOf(GBX, GBX2).forEach { id ->
            store.mergePerson(id, known)
            store.updateSnapshot(id) { it.copy(profile = known, profileSent = null) }
        }
        store.mergePerson(GBX2, known.withPounds(true))
        assertEquals(known.units.copy(pounds = true), store.record(GBX)!!.snapshot.unitsDue)
        assertNull(store.record(GBX2)!!.snapshot.unitsDue)
    }

    @Test fun answersAfterPairingGoToTheOthersToo() = runTest {
        val store = two()
        val feet = BodyUnits(feet = true, pounds = true, joules = false)
        store.tell(GBX2, feet, mapOf(Setting.HOUR_24 to 1)) { personOf(known) }
        assertEquals(mapOf(Setting.HOUR_24 to 1), store.waiting(GBX))
        assertEquals(feet, store.record(GBX)!!.snapshot.unitsDue)
    }

    @Test fun selectedAfterForget() = runTest {
        val store = WatchStore(dataStore())
        store.pair(GBX_100, "AA")
        store.pair(GBX_100, "BB")
        store.select(GBX2)
        assertEquals(GBX2, store.selected.first())
        store.clearWatch(GBX2)
        assertEquals(GBX, store.selected.first())
    }

    @Test fun editsReachOnlyTheirWatch() = runTest {
        val store = WatchStore(dataStore())
        store.pair(GBX_100, "AA")
        store.pair(GBX_100, "BB")
        store.updatePending(GBX2) { it.copy(wtCity = 281) }
        store.updateSnapshot(GBX2) { snapshot }
        store.appendLog(GBX2, log[0])
        assertEquals(WatchRecord(GBX, "AA", 1, WatchSnapshot(), PendingEdits(), emptyList()), store.record(GBX))
        store.clearWatch(GBX)
        assertEquals(snapshot, store.record(GBX2)!!.snapshot)
        assertEquals(281, store.record(GBX2)!!.pending.wtCity)
    }
}
