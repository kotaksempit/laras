package com.kotaksempit.laras.sync

import kotlinx.coroutines.flow.onStart
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.core.DataStore
import com.kotaksempit.laras.GBX2
import com.kotaksempit.laras.protocol.withPounds
import com.kotaksempit.laras.protocol.Profile
import kotlinx.coroutines.awaitAll
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.kotaksempit.laras.GBX
import com.kotaksempit.laras.MTG
import com.kotaksempit.laras.data.AlarmDto
import com.kotaksempit.laras.data.Point
import com.kotaksempit.laras.data.StepData
import com.kotaksempit.laras.data.StatusStore
import com.kotaksempit.laras.data.StepStore
import com.kotaksempit.laras.data.WatchId
import com.kotaksempit.laras.data.WatchSnapshot
import com.kotaksempit.laras.data.WatchStore
import com.kotaksempit.laras.hex
import com.kotaksempit.laras.protocol.BodyUnits
import com.kotaksempit.laras.protocol.Person
import com.kotaksempit.laras.protocol.Message
import com.kotaksempit.laras.protocol.MessageKind
import com.kotaksempit.laras.protocol.Setting
import com.kotaksempit.laras.protocol.SummerTime
import com.kotaksempit.laras.protocol.ZoneEdits
import com.kotaksempit.laras.protocol.Zones
import com.kotaksempit.laras.protocol.TimerSet
import com.kotaksempit.laras.protocol.WatchModel
import com.kotaksempit.laras.protocol.WatchModel.GBX_100
import com.kotaksempit.laras.protocol.WatchModel.MTG_B4000
import com.kotaksempit.laras.protocol.WatchTimer
import com.kotaksempit.laras.protocol.TideSetting
import com.kotaksempit.laras.protocol.tideRecord
import com.kotaksempit.laras.protocol.asSent
import com.kotaksempit.laras.protocol.decodeProfile
import com.kotaksempit.laras.protocol.withFeet
import com.kotaksempit.laras.zone.testTables
import com.kotaksempit.laras.protocol.Hand
import com.kotaksempit.laras.protocol.statusLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Job
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import com.kotaksempit.laras.protocol.edited
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlin.experimental.inv

private const val MINUTE = 60_000L

@OptIn(ExperimentalCoroutinesApi::class)
class WatchRunnerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val appId = "0102030405060708090a"
    private val hour = 3_600_000L

    private class PhoneClock(var now: Instant, var phoneZone: ZoneId) : Clock() {
        override fun instant(): Instant = now
        override fun getZone(): ZoneId = phoneZone
        override fun withZone(zone: ZoneId): Clock = PhoneClock(now, zone)
    }

    private val clock = PhoneClock(Instant.parse("2026-12-22T11:41:09Z"), ZoneId.of("Asia/Kuala_Lumpur"))
    private val uiVisible = MutableStateFlow(false)

    /** On a phone, reading takes [slowMs]; without it, a test runs things in an order that a phone does not. */
    private suspend fun TestScope.store(vararg paired: WatchModel, synced: Boolean = true, slowMs: Long = 0): WatchStore {
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "watch.preferences_pb") }
        ds.edit { it[stringPreferencesKey("app_id")] = appId }
        val slow = object : DataStore<Preferences> by ds {
            override val data = ds.data.onStart { delay(slowMs) }
        }
        return WatchStore(if (slowMs > 0) slow else ds).also { s ->
            paired.forEach { m ->
                s.setDevice(WatchId(m), m.name, 1)
                if (synced) s.updateSnapshot(WatchId(m)) { WatchSnapshot(lastSyncEpochMs = 1) }
            }
        }
    }

    private fun io(model: WatchModel, reason: Int, id: String = appId) = FakeWatchIo(
        mapOf(
            0x22 to listOf(id.hexToByteArray() + byteArrayOf(2)),
            0x23 to listOf("CASIO".toByteArray()),
            0x10 to listOf(hex("00 00 00 00 00 00 00") + reason.toByte()),
            0x11 to listOf(hex("00 00 00 06 00 00 00 00 00 01 00 80 1E 00")),
            0x15 to listOf(hex("50 00 05 1E")),
            0x16 to listOf(ByteArray(16)),
            0x1D to listOf(if (model == GBX_100) hex("00 01 02 02 45 76 00 00 FF FF FF FF FF FF") else hex("00 01 06 06 45 76 A0 00 FF FF FF FF FF FF")),
            0x1E to listOf(hex("00 45 76 20 04 00"), hex("01 00 00 00 00 00")),
        ),
    )

    /** A runner with a scripted watch; [gates] and [writeGates] hold up the nth link. */
    private inner class Rig(
        scope: TestScope,
        val store: WatchStore,
        val model: WatchModel,
        val io: FakeWatchIo,
        val gates: Map<Int, CompletableDeferred<Unit>> = emptyMap(),
        val writeGates: Map<Int, CompletableDeferred<Unit>> = emptyMap(),
        val setupGates: Map<Int, CompletableDeferred<Unit>> = emptyMap(),
        val steps: StepStore? = null,
        val runs: Runs? = null,
        val tide: FakeTideWatch? = null,
        val id: WatchId = WatchId(model),
        val phone: MutableStateFlow<List<PhoneMessage>?> = MutableStateFlow(null),
        val slowSteps: Boolean = false,
        val status: StatusStore? = null,
        val newBulk: (Int) -> FakeBulk = { goodSteps() },
    ) {
        val runWatch = FakeRunWatch()
        val links = mutableListOf<FakeWatchLink>()
        val bulks = mutableListOf<FakeBulk>()
        val notes = mutableListOf<String>()
        val finds = mutableListOf<Boolean>()
        var stepsSaved = 0
        val runner = WatchRunner(id, scope.backgroundScope, store, testTables, clock, uiVisible, notes::add, steps, { stepsSaved++ }, runs, tideRecords::get, find = finds::add, phone = phone, status = status) {
            val bulk = newBulk(links.size).also(bulks::add)
            val rest = if (runs == null) bulk else StepsAndRuns(if (slowSteps) SlowBulk(bulk) else bulk, runWatch)
            FakeWatchLink(io, gates[links.size], writeGates[links.size], setupGates[links.size], if (tide == null) rest else TideAndRest(rest, tide)).also(links::add)
        }
        val stepReads get() = bulks.sumOf { b -> b.events.count { it == "00 11 00 00 00" } }
        val connected get() = runner.connected.value
    }

    private fun msg(key: String, mark: String = "1") =
        PhoneMessage(key, mark, key.last().code.toLong(), quiet = false, Message(MessageKind.Other, java.time.LocalDateTime.of(2026, 12, 25, 14, 0), "Mail", key, "secret"))

    private val messageSettings = "30 00 02 01 00 03 00 2F 28 00 28 00 28 00 FA 00"

    private fun messageIo(settings: String = messageSettings) = FakeWatchIo(
        io(GBX_100, 10).responses + mapOf(0x28 to listOf(hex("06 20 01 00 BA 01 00 00")), 0x13 to listOf(hex("06 00 00 00 00 00 00 00 00 01 02"))),
        mapOf("3D 30" to listOf(hex(settings))),
    )

    private suspend fun TestScope.messageRig(store: WatchStore, phone: List<PhoneMessage>?, settings: String = messageSettings) =
        Rig(this, store, GBX_100, messageIo(settings), phone = MutableStateFlow(phone)).also {
            it.runner.startLoop()
            runCurrent()
        }

    /** The nth link's messages, with 0 for the first id, 1 for the second... */
    private fun Rig.sent(link: Int = links.lastIndex): List<String> {
        val ids = links.flatMap { it.messages }.map { it.drop(1).substringBefore(" ") }.distinct()
        return links[link].messages.map { m -> m.take(1) + ids.indexOf(m.drop(1).substringBefore(" ")) + m.drop(1).substringAfter(" ", "").let { if (it.isEmpty()) "" else " $it" } }
    }

    private fun TestScope.ready(rig: Rig, how: String = "01") {
        rig.links.last().say("3D $how 00 02")
        advanceTimeBy(8_000)
    }

    @Test fun messagesWaitUntilTheWatchTakesThem() = runTest {
        val rig = messageRig(store(GBX_100), listOf(msg("b"), msg("a")))
        advanceTimeBy(5_000)
        assertEquals(emptyList<String>(), rig.sent())
        ready(rig)
        assertEquals(listOf("+0 a", "+1 ! b"), rig.sent())
        assertEquals(2, rig.runner.messagesOn.first())
        assertFalse(rig.notes.any { "secret" in it })
    }

    @Test fun messagesGoAnywayIfTheWatchNeverSaysSo() = runTest {
        val rig = messageRig(store(GBX_100), listOf(msg("a")))
        advanceTimeBy(20_000)
        assertEquals(listOf("+0 ! a"), rig.sent())
    }

    @Test fun readOnThePhoneGoneFromTheWatch() = runTest {
        val rig = messageRig(store(GBX_100), listOf(msg("a"), msg("b")))
        ready(rig)
        rig.phone.value = listOf(msg("b"))
        advanceTimeBy(3_000)
        assertEquals(listOf("+0 a", "+1 ! b", "-0"), rig.sent())
        rig.phone.value = listOf(msg("b", "2"))
        advanceTimeBy(3_000)
        assertEquals(listOf("-1", "+2 ! b"), rig.sent().drop(3))
        assertEquals(1, rig.runner.messagesOn.first())
    }

    /** Casio's app forgets what is on the watch, and leaves these there. */
    @Test fun readWhileTheWatchWasAwayOrTheAppEnded() = runTest {
        val store = store(GBX_100)
        val rig = messageRig(store, listOf(msg("a"), msg("b"), msg("c")))
        ready(rig)
        rig.links[0].drop()
        rig.phone.value = listOf(msg("b"), msg("c"))
        advanceTimeBy(60_000)
        ready(rig)
        assertEquals(listOf("-0"), rig.sent(1))
        val idOfB = rig.links[0].messages[1].drop(1).substringBefore(" ")
        rig.runner.stop()

        val later = messageRig(store, null)
        ready(later)
        assertEquals("not known yet what the phone shows", emptyList<String>(), later.sent())
        later.phone.value = listOf(msg("c"))
        advanceTimeBy(3_000)
        assertEquals(listOf("-$idOfB"), later.links[0].messages)
    }

    @Test fun lostWhileSending() = runTest {
        val rig = messageRig(store(GBX_100), listOf(msg("a")))
        rig.links[0].dropAtMessage = 1
        ready(rig)
        advanceTimeBy(60_000)
        ready(rig)
        assertEquals("it may have arrived", listOf("-0", "+1 ! a"), rig.sent(1))
    }

    @Test fun lostBeforeARemovalIsSure() = runTest {
        val rig = messageRig(store(GBX_100), listOf(msg("a")))
        ready(rig)
        rig.links[0].dropAtMessage = 1
        rig.phone.value = listOf(msg("a", "2"))
        advanceTimeBy(60_000)
        ready(rig)
        assertEquals(listOf("-0", "+1 ! a"), rig.sent(1))
    }

    @Test fun quietDuringARun() = runTest {
        val rig = messageRig(store(GBX_100), emptyList())
        ready(rig)
        ready(rig, "12")
        rig.phone.value = listOf(msg("a"))
        advanceTimeBy(hour)
        assertEquals(emptyList<String>(), rig.sent())
        ready(rig, "02")
        assertEquals(listOf("+0 ! a"), rig.sent())
    }

    @Test fun turnedOffOnTheWatch() = runTest {
        val rig = messageRig(store(GBX_100), listOf(msg("a")), messageSettings.replace("03 00 2F", "03 01 2F"))
        ready(rig)
        advanceTimeBy(60_000)
        assertEquals(emptyList<String>(), rig.sent())
    }

    /** Turned off and on with the watch's own buttons: it says so by itself. */
    @Test fun turnedOnAgainOnTheWatch() = runTest {
        val rig = messageRig(store(GBX_100), listOf(msg("a")), messageSettings.replace("03 00 2F", "03 07 2F"))
        ready(rig, "20")
        assertEquals(0, rig.store.record(rig.id)?.snapshot?.settings?.get(Setting.MESSAGES))
        rig.links.last().say("3D 00 00 02 01 00 03 00 2F 28 00 28 00 28 00 FA 00")
        advanceTimeBy(5_000)
        assertEquals(1, rig.store.record(rig.id)?.snapshot?.settings?.get(Setting.MESSAGES))
        assertEquals(listOf("+0 ! a"), rig.sent())
    }

    /** Another message in a chat that asks not to alert again. */
    @Test fun quietChangesDoNotPopUp() = runTest {
        val rig = messageRig(store(GBX_100), listOf(msg("a"), msg("b")))
        ready(rig)
        val m = msg("a", "2")
        rig.phone.value = listOf(PhoneMessage(m.key, m.mark, 1_000, quiet = true, m.message))
        advanceTimeBy(5_000)
        assertEquals(listOf("-0", "-1", "+2 a"), rig.sent().drop(2))
    }

    @Test fun clearingTheWatch() = runTest {
        val rig = messageRig(store(GBX_100), listOf(msg("a"), msg("b")))
        ready(rig)
        rig.runner.clearMessages()
        advanceTimeBy(3_000)
        assertEquals(listOf("-0", "-1"), rig.sent().drop(2))
        assertEquals(0, rig.runner.messagesOn.first())
        rig.phone.value = listOf(msg("a"), msg("b"), msg("c"))
        advanceTimeBy(3_000)
        assertEquals(listOf("+2 ! c"), rig.sent().drop(4))
        rig.links[0].drop()
        runCurrent()
        rig.runner.clearMessages()
        advanceTimeBy(60_000)
        ready(rig)
        assertEquals("once it is back", listOf("-2"), rig.sent(1))
    }

    @Test fun clearingWithoutKnowingThePhonesList() = runTest {
        val store = store(GBX_100)
        val rig = messageRig(store, listOf(msg("a")))
        ready(rig)
        rig.phone.value = null // notification access was taken away
        rig.runner.clearMessages()
        advanceTimeBy(3_000)
        assertEquals(listOf("-0"), rig.sent().drop(1))
        rig.phone.value = listOf(msg("a"))
        advanceTimeBy(3_000)
        assertEquals("does not come back", 2, rig.sent().size)
    }

    @Test fun soundForSomeIsOneWrite() = runTest {
        val rig = freshRig().also { it.connect(this) }
        val both = listOf(Setting.SOUND, Setting.SOUND_FOR)
        backgroundScope.launch { rig.runner.changeSettings(both, 800) { mapOf(Setting.SOUND to 1, Setting.SOUND_FOR to it.getValue(Setting.SOUND_FOR) - 1) } }
        backgroundScope.launch { rig.runner.changeSettings(both, 800) { mapOf(Setting.SOUND to 1, Setting.SOUND_FOR to it.getValue(Setting.SOUND_FOR) - 2) } }
        advanceTimeBy(2_000)
        assertEquals(listOf("42 09 FC 1F FF 1F"), rig.writesOf("42"))
        assertTrue(rig.record().pending.isEmpty)
    }

    /** As Casio's app writes them: with what is being changed in place of the answer's first byte. */
    @Test fun messageSettingsAsCasioWritesThem() = runTest {
        val rig = messageRig(store(GBX_100), null)
        advanceTimeBy(5_000)
        rig.runner.changeSetting(Setting.MESSAGES) { 2 }
        rig.runner.changeSetting(Setting.ARABIC) { 2 }
        assertEquals(
            listOf("3D 32 00 02 01 00 03 02 2F 28 00 28 00 28 00 FA 00", "3D 31 02 02 01 00 03 00 2F 28 00 28 00 28 00 FA 00"),
            rig.io.writes.filter { it.startsWith("3D") },
        )
    }

    @Test fun gbxStaysConnectedWhenUiHidden() = runTest {
        val rig = Rig(this, store(GBX_100), GBX_100, io(GBX_100, 10))
        rig.runner.startLoop()
        runCurrent()
        advanceTimeBy(hour)
        assertTrue(rig.connected)
        assertEquals(1, rig.links.size)
        assertFalse(rig.links[0].closed)
        assertEquals(1, rig.io.writeClasses.count { it == "11" })
    }

    @Test fun gbxReconnectsAfterDrop() = runTest {
        val rig = Rig(this, store(GBX_100), GBX_100, io(GBX_100, 10))
        rig.runner.startLoop()
        runCurrent()
        rig.links[0].drop()
        runCurrent()
        assertEquals(listOf(false, true), rig.links.map { it.autoConnect })
        assertTrue(rig.links[0].closed)
        assertTrue(rig.connected)
        assertEquals(2, rig.io.writeClasses.count { it == "09" })
    }

    @Test fun mtgClosesWhenUiHidden() = runTest {
        val rig = Rig(this, store(MTG_B4000), MTG_B4000, io(MTG_B4000, 1))
        rig.runner.appeared()
        runCurrent()
        advanceTimeBy(hour)
        assertEquals("11", rig.io.writeClasses.last())
        assertTrue(rig.links.single().closed)
        assertFalse(rig.connected)
    }

    @Test fun mtgHeldWhileUiVisible() = runTest {
        uiVisible.value = true
        val rig = Rig(this, store(MTG_B4000), MTG_B4000, io(MTG_B4000, 1))
        rig.runner.appeared()
        runCurrent()
        assertTrue(rig.connected)
        uiVisible.value = false
        runCurrent()
        assertFalse(rig.connected)
        assertTrue(rig.links.single().closed)
    }

    @Test fun wakeRestartsAWaitingConnect() = runTest {
        val rig = Rig(this, store(GBX_100), GBX_100, io(GBX_100, 10), gates = mapOf(1 to CompletableDeferred()))
        rig.runner.startLoop()
        runCurrent()
        rig.links[0].drop()
        advanceTimeBy(hour)
        assertFalse(rig.connected)
        rig.runner.wake()
        runCurrent()
        assertTrue(rig.links[1].closed)
        assertEquals(false, rig.links[2].autoConnect)
        assertTrue(rig.connected)
    }

    /** An attempt begun while Bluetooth was off can only time out, and the watch may stop calling before that. */
    @Test fun bluetoothOnReplacesADirectAttempt() = runTest {
        val rig = Rig(this, store(GBX_100), GBX_100, io(GBX_100, 10), gates = mapOf(0 to CompletableDeferred()))
        rig.runner.startLoop()
        runCurrent()
        rig.runner.appeared()
        runCurrent()
        assertEquals(1, rig.links.size) // that alone is no reason to start over
        rig.runner.bluetoothOn()
        runCurrent()
        assertTrue(rig.links[0].closed)
        assertEquals(false, rig.links[1].autoConnect)
        assertTrue(rig.connected)
        advanceTimeBy(hour)
        assertEquals(2, rig.links.size)
    }

    @Test fun bluetoothOnReplacesAWaitingConnectOnce() = runTest {
        val rig = Rig(this, store(GBX_100), GBX_100, io(GBX_100, 10), gates = mapOf(1 to CompletableDeferred()))
        rig.runner.startLoop()
        runCurrent()
        rig.links[0].drop()
        advanceTimeBy(MINUTE)
        rig.runner.bluetoothOn()
        advanceTimeBy(MINUTE)
        assertEquals(listOf(false, true, false), rig.links.map { it.autoConnect })
        assertTrue(rig.connected)
    }

    @Test fun wakeLeavesAConnectionBeingSetUpAlone() = runTest {
        // The "watch appeared" event arrives just as a waiting connection comes up.
        val setup = CompletableDeferred<Unit>()
        val rig = Rig(this, store(GBX_100), GBX_100, io(GBX_100, 10), setupGates = mapOf(1 to setup))
        rig.runner.startLoop()
        runCurrent()
        rig.links[0].drop()
        runCurrent()
        rig.runner.appeared()
        runCurrent()
        assertFalse(rig.links[1].closed)
        setup.complete(Unit)
        runCurrent()
        assertTrue(rig.connected)
        assertEquals(2, rig.links.size)
    }

    @Test fun linkLostEndsASessionTheSystemStillReportsUp() = runTest {
        val rig = connectedGbx()
        rig.runner.linkLost()
        runCurrent()
        assertTrue(rig.links[0].closed)
        assertEquals(true, rig.links[1].autoConnect)
    }

    @Test fun wakeLeavesALiveSessionAlone() = runTest {
        val rig = Rig(this, store(GBX_100), GBX_100, io(GBX_100, 10))
        rig.runner.startLoop()
        runCurrent()
        rig.runner.wake()
        rig.runner.appeared()
        advanceTimeBy(hour)
        assertTrue(rig.connected)
        assertEquals(1, rig.links.size)
    }

    @Test fun mismatchStopsLoop() = runTest {
        val rig = Rig(this, store(GBX_100), GBX_100, io(GBX_100, 10, id = "ff".repeat(10)))
        rig.runner.startLoop()
        runCurrent()
        advanceTimeBy(hour)
        rig.runner.appeared()
        advanceTimeBy(hour)
        assertTrue(rig.store.record(GBX)!!.snapshot.needsRepair)
        assertEquals(1, rig.links.size)
        assertTrue(rig.links[0].closed)
        assertEquals(emptyList<String>(), rig.io.writes)
    }

    @Test fun stopEndsOnlyThisWatch() = runTest {
        uiVisible.value = true
        val store = store(MTG_B4000, GBX_100)
        val mtg = Rig(this, store, MTG_B4000, io(MTG_B4000, 1))
        val gbx = Rig(this, store, GBX_100, io(GBX_100, 10))
        mtg.runner.appeared()
        gbx.runner.startLoop()
        runCurrent()
        gbx.runner.stop()
        advanceTimeBy(hour)
        assertFalse(gbx.connected)
        assertTrue(gbx.links.single().closed)
        assertTrue(mtg.connected)
    }

    @Test fun bothSessionsRunTogether() = runTest {
        val store = store(MTG_B4000, GBX_100)
        val mtg = Rig(this, store, MTG_B4000, io(MTG_B4000, 1), writeGates = mapOf(0 to CompletableDeferred()))
        val gbx = Rig(this, store, GBX_100, io(GBX_100, 10))
        mtg.runner.appeared()
        gbx.runner.appeared()
        runCurrent()
        assertTrue(gbx.connected)
        assertEquals(emptyList<String>(), mtg.io.writes)
    }

    @Test fun refreshSendsTimeOnly() = runTest {
        val rig = connectedGbx()
        rig.runner.refresh()
        assertEquals(listOf("09"), rig.io.writeClasses)
    }

    @Test fun refreshSendsZonesOnZoneChange() = runTest {
        val rig = connectedGbx()
        clock.phoneZone = ZoneId.of("Asia/Tokyo")
        rig.runner.refresh()
        assertEquals("21 00 01", rig.io.writes.first())
        assertTrue(rig.io.writes.any { it.startsWith("1F 00 28 54 4F") })
        assertEquals("09 EA 07 0C 16 14 29 09 02 00 01", rig.io.writes.last())
        rig.io.writes.clear()
        rig.runner.refresh()
        assertEquals(listOf("09"), rig.io.writeClasses)
    }

    @Test fun gbxSummerTimeGoesOutAtOnce() = runTest {
        val rig = connectedGbx(io(GBX_100, 10).also { it.stores += 0x1D })
        val before = rig.record().snapshot.zones!!
        rig.runner.changeZones(ZoneEdits(worldOnMain = true, homeSummer = SummerTime.On))
        assertEquals("nothing to swap here", listOf("21 00 03"), rig.io.writes.filter { it.startsWith("21 00") })
        assertEquals(before.copy(homeSummer = SummerTime.On), rig.record().snapshot.zones)
        assertTrue(rig.record().pending.isEmpty)
    }

    /** What was set by hand was for the city before. */
    @Test fun aNewZoneOfThePhoneIsKnownAtOnce() = runTest {
        val rig = connectedGbx(io(GBX_100, 10).also { it.stores += 0x1D })
        rig.runner.changeZones(ZoneEdits(homeSummer = SummerTime.On))
        clock.phoneZone = ZoneId.of("Asia/Tokyo")
        rig.runner.refresh()
        val zones = rig.record().snapshot.zones!!
        assertEquals(testTables.homeCityFor(clock.phoneZone)!!.cityNo to SummerTime.Auto, zones.home to zones.homeSummer)
    }

    @Test fun refreshOffWhenAutoSyncOff() = runTest {
        val rig = connectedGbx()
        rig.runner.setAutoAdjust(false)
        rig.runner.refresh()
        assertEquals(emptyList<String>(), rig.io.writes)
        assertTrue(rig.store.record(GBX)!!.pending.isEmpty)
    }

    @Test fun failedZoneRefreshReconnects() = runTest {
        val rig = connectedGbx(io(GBX_100, 10).also { it.failOnce("21 00 01") })
        clock.phoneZone = ZoneId.of("Asia/Tokyo")
        rig.runner.refresh()
        runCurrent()
        assertTrue(rig.links[0].closed)
        assertEquals(2, rig.links.size)
        assertTrue(rig.connected)
        assertTrue(rig.io.writes.any { it.startsWith("1F 00 28 54 4F") })
    }

    @Test fun editWhileDisconnectedIsPendingThenApplied() = runTest {
        val store = store(GBX_100)
        val rig = Rig(this, store, GBX_100, io(GBX_100, 10))
        rig.runner.setWtCity(281)
        assertEquals(281, store.record(GBX)!!.pending.wtCity)
        rig.runner.startLoop()
        runCurrent()
        assertTrue(rig.io.writes.contains("1E 01 19 01 24 04 00"))
        assertTrue(store.record(GBX)!!.pending.isEmpty)
    }

    @Test fun tellsWhileACityGoesOut() = runTest {
        val rig = Rig(this, store(GBX_100), GBX_100, io(GBX_100, 10))
        val seen = mutableListOf<Boolean>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { rig.runner.sendingCity.collect { seen += it > 0 } }
        rig.runner.setWtCity(281)
        assertEquals(listOf(false, true, false), seen)
    }

    @Test fun editDuringSyncIsAppliedOnTheSameConnection() = runTest {
        val gate = CompletableDeferred<Unit>()
        val store = store(GBX_100)
        val rig = Rig(this, store, GBX_100, io(GBX_100, 10), writeGates = mapOf(0 to gate))
        rig.runner.startLoop()
        runCurrent()
        rig.runner.setWtCity(281)
        gate.complete(Unit)
        runCurrent()
        assertEquals(1, rig.links.size)
        assertTrue(rig.io.writes.contains("1E 01 19 01 24 04 00"))
        assertTrue(store.record(GBX)!!.pending.isEmpty)
    }

    @Test fun failedEditOnGbxReconnects() = runTest {
        val rig = connectedGbx() // the fake never stores the change, so the read-back fails
        assertFalse(rig.runner.setAlarm(2) { it.copy(enabled = true, hour = 7) })
        advanceTimeBy(24 * hour)
        // One reconnect retries it; a watch that still refuses is not reconnected over and over.
        assertEquals(2, rig.links.size)
        assertTrue(rig.connected)
        assertEquals(7, rig.store.record(GBX)!!.pending.alarms!![2].hour)
    }

    @Test fun alarmEditedDuringSyncIsShownAndSent() = runTest {
        val gate = CompletableDeferred<Unit>()
        val store = store(GBX_100)
        store.updateSnapshot(GBX) { it.copy(alarms = List(5) { AlarmDto(false, false, 0, 0) }) }
        val watch = io(GBX_100, 10).also { it.stores += listOf(0x15, 0x16) }
        val rig = Rig(this, store, GBX_100, watch, writeGates = mapOf(0 to gate))
        rig.runner.startLoop()
        runCurrent()
        rig.runner.setAlarm(2) { it.copy(enabled = true, hour = 7) }
        gate.complete(Unit)
        runCurrent()
        val record = store.record(GBX)!!
        assertEquals(1, rig.links.size)
        assertTrue(record.pending.isEmpty)
        assertEquals(AlarmDto(true, false, 7, 0, snooze = false), record.snapshot.alarms[2])
        assertTrue(watch.writes.any { it.startsWith("16 00 00 00 00 40 00 07 00") })
    }

    @Test fun failedEditFromDuringSyncReconnectsOnce() = runTest {
        val gate = CompletableDeferred<Unit>()
        val store = store(GBX_100)
        store.updateSnapshot(GBX) { it.copy(alarms = List(5) { AlarmDto(false, false, 0, 0) }) }
        val rig = Rig(this, store, GBX_100, io(GBX_100, 10), writeGates = mapOf(0 to gate))
        rig.runner.startLoop()
        runCurrent()
        rig.runner.setAlarm(2) { it.copy(enabled = true, hour = 7) }
        gate.complete(Unit)
        advanceTimeBy(24 * hour)
        assertEquals(2, rig.links.size)
        assertTrue(rig.connected)
        assertFalse(store.record(GBX)!!.pending.isEmpty)
    }

    @Test fun quickAlarmEditsBothSurvive() = runTest {
        val rig = connectedGbx(io(GBX_100, 10).also { it.stores += listOf(0x15, 0x16) })
        val first = async { rig.runner.setAlarm(1) { it.copy(enabled = true) } }
        val second = async { rig.runner.setAlarm(2) { it.copy(enabled = true) } }
        assertTrue(first.await() && second.await())
        assertEquals(listOf(true, true, true, false, false), rig.store.record(GBX)!!.snapshot.alarms.map { it.enabled })
        assertEquals("16 40 00 00 00 40 00 00 00 00 00 00 00 00 00 00 00", rig.io.writes.last())
    }

    @Test fun wakeDuringASessionDoesNotDisturbTheNextReconnect() = runTest {
        val rig = Rig(this, store(GBX_100), GBX_100, io(GBX_100, 10), gates = mapOf(1 to CompletableDeferred()))
        rig.runner.startLoop()
        runCurrent()
        rig.runner.wake()
        rig.links[0].drop()
        advanceTimeBy(hour)
        assertEquals(2, rig.links.size)
        assertFalse(rig.links[1].closed)
    }

    @Test fun failedDirectAttemptIsFollowedByAWaitingOneAtOnce() = runTest {
        val outOfRange = CompletableDeferred<Unit>().also { it.completeExceptionally(IOException("timeout")) }
        val rig = Rig(this, store(MTG_B4000), MTG_B4000, io(MTG_B4000, 3), gates = mapOf(0 to outOfRange, 1 to CompletableDeferred()))
        rig.runner.startLoop()
        runCurrent()
        assertEquals(listOf(false, true), rig.links.map { it.autoConnect })
    }

    @Test fun bondsOnlyOnFirstPairing() = runTest {
        val rig = Rig(this, store(GBX_100, synced = false), GBX_100, io(GBX_100, 9))
        rig.runner.startLoop()
        runCurrent()
        assertTrue(rig.connected)
        assertEquals(1, rig.links[0].bondRequests)
        rig.links[0].drop()
        runCurrent()
        assertEquals(0, rig.links[1].bondRequests)
    }

    @Test fun failingWatchIsRetriedLessAndLess() = runTest {
        val broken = FakeWatchIo(mapOf(0x22 to listOf(WatchTimeout())))
        val rig = Rig(this, store(GBX_100), GBX_100, broken)
        rig.runner.startLoop()
        runCurrent()
        advanceTimeBy(24 * hour)
        assertTrue("${rig.links.size} attempts", rig.links.size in 90..110)
        assertTrue(rig.links.dropLast(1).all { it.closed })
    }

    /** Takes as long as the owner's watch. */
    private class SlowBulk(private val bulk: BulkIo) : BulkIo by bulk {
        override suspend fun next() = bulk.next().also { delay(1_000) }
    }

    /** Steps from one fake, runs from the other. */
    private class StepsAndRuns(private val steps: BulkIo, private val runs: BulkIo) : BulkIo {
        private var last = steps
        override suspend fun request(value: ByteArray) {
            last = if (value[1].toInt() in 0x1C..0x20) runs else steps
            last.request(value)
        }
        override suspend fun send(value: ByteArray) = runs.send(value)
        override suspend fun next() = last.next()
    }

    private class TideAndRest(private val rest: BulkIo, private val tide: BulkIo) : BulkIo {
        private var last = rest
        override suspend fun request(value: ByteArray) {
            last = if (value[1].toInt() == 0x23) tide else rest
            last.request(value)
        }
        override suspend fun send(value: ByteArray) = last.send(value)
        override suspend fun next() = last.next()
    }

    private class NoPositions : Positions {
        override suspend fun start(onPoint: (Point) -> Unit) = false
        override fun stop() {}
    }

    private val saved = mutableListOf<RawRun>()
    private var runsSeen = 0
    private val ready = "3D 01 02 02 01 00 03 00 2F 28 00 28 00 28 00 FA 00"
    private val paused = "3D 11 02 02 01 00 03 00 2F 28 00 28 00 28 00 FA 00"
    private val condition = "28 06 21 00 00 BA 01 01 00"
    private val noLocation = "48 04 00 C8 00 14 0A 00 00 34 01 40 01 01 00 DC 05"

    /** Time in the run code is the test's. */
    private fun TestScope.runs(): Runs {
        val tracker = RunTracker(
            backgroundScope, { currentTime }, NoPositions(), { false }, { throw IOException() }, File(tmp.root, "current.json"), {},
        )
        return Runs(tracker, { start -> saved.any { it.header.start == start } }, { saved += it }) { runsSeen++ }
    }

    /** A GBX-100 that also hands over runs, not connected yet. */
    private suspend fun TestScope.runningGbx(io: FakeWatchIo = io(GBX_100, 10), gates: Map<Int, CompletableDeferred<Unit>> = emptyMap()): Rig =
        Rig(this, store(GBX_100), GBX_100, io, setupGates = gates, steps = stepStore(), runs = runs())

    private fun Rig.looks() = runWatch.sent.count { it.startsWith("R 00 1C") }

    @Test fun readsRunsAfterSteps() = runTest {
        val rig = runningGbx()
        rig.runner.startLoop()
        advanceTimeBy(MINUTE)
        assertEquals(1, rig.stepReads)
        assertEquals(2, saved.size)
        assertEquals(1, runsSeen)
        assertTrue(rig.connected)
    }

    @Test fun waitsForReady() = runTest {
        val rig = runningGbx()
        rig.runner.startLoop()
        rig.links.also { runCurrent() }[0].say(paused)
        // The first look may have begun; what counts is that none starts while paused.
        advanceTimeBy(5 * MINUTE)
        val before = rig.looks()
        rig.links[0].say(condition)
        advanceTimeBy(5 * MINUTE)
        assertEquals(before, rig.looks())
        rig.links[0].say(ready)
        advanceTimeBy(MINUTE)
        assertEquals(before + 1, rig.looks())
    }

    @Test fun busyWaitsForReady() = runTest {
        val rig = runningGbx()
        rig.runWatch.busy = 1
        rig.runner.startLoop()
        advanceTimeBy(5 * MINUTE)
        assertEquals(1, rig.looks())
        assertEquals(0, saved.size)
        rig.links[0].say(ready)
        advanceTimeBy(MINUTE)
        assertEquals(2, saved.size)
    }

    @Test fun startIsAnswered() = runTest {
        val rig = runningGbx()
        rig.runner.startLoop()
        advanceTimeBy(MINUTE)
        rig.links[0].say("48 00")
        runCurrent()
        assertEquals(noLocation, rig.io.writes.last())
    }

    @Test fun startDuringSyncIsAnsweredAfter() = runTest {
        val gate = CompletableDeferred<Unit>()
        val rig = runningGbx(gates = mapOf(0 to gate))
        rig.runner.startLoop()
        runCurrent()
        rig.links[0].say("48 00")
        runCurrent()
        assertEquals(emptyList<String>(), rig.io.writes)
        gate.complete(Unit)
        runCurrent()
        assertTrue(rig.io.writes.indexOf(noLocation) > rig.io.writeClasses.indexOf("09"))
    }

    @Test fun nothingIsReadDuringARunThenAllWhenSaved() = runTest {
        val rig = runningGbx()
        rig.runWatch.busy = 100
        rig.runner.startLoop()
        advanceTimeBy(MINUTE)
        rig.links[0].say("48 00")
        runCurrent()
        rig.links[0].say(ready)
        advanceTimeBy(20 * MINUTE)
        assertTrue(rig.runs!!.tracker.underWay.value)
        assertEquals(0, saved.size)
        rig.runWatch.busy = 0
        rig.links[0].say(condition)
        advanceTimeBy(MINUTE)
        assertEquals(2, saved.size)
    }

    /** Seen twice on the owner's watch on 2026-12-23: no word at the end of a workout. */
    @Test fun runThatEndsWithoutAWordIsCollected() = runTest {
        val rig = runningGbx()
        rig.runWatch.busy = 100
        rig.runner.startLoop()
        advanceTimeBy(MINUTE)
        rig.links[0].say("48 00")
        advanceTimeBy(40 * MINUTE)
        assertTrue(rig.runs!!.tracker.underWay.value)
        rig.runWatch.busy = 0
        advanceTimeBy(4 * MINUTE)
        assertFalse(rig.runs.tracker.underWay.value)
        assertEquals(2, saved.size)
    }

    @Test fun watchIsNotAskedRightAfterAStart() = runTest {
        val rig = runningGbx()
        rig.runner.startLoop()
        advanceTimeBy(MINUTE)
        rig.links[0].say("48 00")
        advanceTimeBy(2 * MINUTE)
        assertEquals(1, rig.looks())
        assertTrue(rig.runs!!.tracker.underWay.value)
    }

    @Test fun watchIsAskedNowAndThenDuringARun() = runTest {
        val rig = runningGbx()
        rig.runner.startLoop()
        advanceTimeBy(MINUTE)
        rig.runWatch.busy = 100
        rig.links[0].say("48 00")
        advanceTimeBy(30 * MINUTE + 1_000)
        assertEquals(1 + 10, rig.looks())
    }

    @Test fun readsAfterStop() = runTest {
        val rig = runningGbx()
        rig.runner.startLoop()
        advanceTimeBy(MINUTE)
        rig.links[0].say("48 00")
        rig.links[0].say("48 01")
        advanceTimeBy(5_000)
        assertEquals(1, rig.looks()) // the watch needs time to save
        advanceTimeBy(MINUTE)
        assertEquals(2, rig.looks())
    }

    @Test fun startInterruptsARead() = runTest {
        val rig = runningGbx()
        rig.runWatch.onRead = { if (it == 0x47A000) rig.links[0].say("48 00") }
        rig.runner.startLoop()
        advanceTimeBy(2 * MINUTE)
        assertEquals(0, saved.size)
        assertTrue(noLocation in rig.io.writes)
        assertEquals("R 03 1C 00 00 00 00 00 00 00 00", rig.runWatch.sent.last())
    }

    @Test fun editInterruptsRunRead() = runTest {
        val watch = io(GBX_100, 10).also { it.stores += listOf(0x15, 0x16) }
        val rig = runningGbx(watch)
        var edits = 0
        rig.runWatch.onRead = {
            if (it == 0x47C000 && edits++ == 0) {
                launch { rig.runner.setAlarm(2) { a -> a.copy(enabled = true) } }
                delay(100)
            }
        }
        rig.runner.startLoop()
        runCurrent()
        watch.writes.clear()
        advanceTimeBy(MINUTE)
        assertTrue(watch.writeClasses.contains("16"))
        assertEquals(2, rig.looks())
        assertEquals(2, saved.size)
        assertEquals(1, rig.runWatch.reads.count { it == 0x47A000 }) // the saved one is not read again
    }

    /** Seen on the owner's phone: a call reached the watch 11 s later, once the run session had been opened and closed. */
    @Test fun messageDoesNotWaitForTheRunSessionToOpen() = runTest {
        val phone = MutableStateFlow<List<PhoneMessage>?>(emptyList())
        val rig = Rig(this, store(GBX_100, slowMs = 5), GBX_100, messageIo(), steps = stepStore(), runs = runs(), slowSteps = true, phone = phone)
        rig.runWatch.openDelayMs = 9_000
        rig.runWatch.onRead = { throw AssertionError("not open yet") }
        rig.runner.startLoop()
        while (!rig.connected) advanceTimeBy(10)
        rig.links[0].say(ready)
        while (rig.looks() == 0) advanceTimeBy(100)
        advanceTimeBy(1_000)
        phone.value = listOf(msg("a"))
        advanceTimeBy(1_000)
        assertEquals(listOf("+0 ! a"), rig.sent())
        assertEquals("R 03 1C 00 00 00 00 00 00 00 00", rig.runWatch.sent.last())

        rig.runWatch.onRead = {}
        advanceTimeBy(10_000)
        assertEquals("the watch may still be busy with the first", 1, rig.looks())
        advanceTimeBy(MINUTE)
        assertEquals(2, rig.looks())
        assertEquals(2, saved.size)
    }

    @Test fun howToWriteMessagesIsKnownBeforeTheFirst() = runTest {
        val rig = messageRig(store(GBX_100), emptyList())
        ready(rig)
        val before = rig.io.reads.size
        assertTrue("28" in rig.io.reads.map { it.take(2) })
        rig.phone.value = listOf(msg("a"))
        advanceTimeBy(1_000)
        assertEquals(listOf("+0 ! a"), rig.sent())
        assertEquals(before, rig.io.reads.size)
    }

    @Test fun failedReadKeepsTheConnectionAndIsTriedAgain() = runTest {
        val rig = runningGbx()
        rig.runWatch.dropAt = 0x47A000
        rig.runner.startLoop()
        advanceTimeBy(MINUTE)
        assertTrue(rig.connected)
        assertEquals("synced", rig.store.record(GBX)!!.snapshot.lastResult)
        rig.runWatch.dropAt = null
        advanceTimeBy(15 * MINUTE)
        assertEquals(2, saved.size)
        assertEquals(1, rig.links.size)
    }

    @Test fun lookLostWithTheLinkIsMadeUpFor() = runTest {
        val rig = runningGbx()
        rig.runner.startLoop()
        advanceTimeBy(MINUTE)
        saved.clear()
        rig.links[0].say("48 00")
        rig.links[0].say("48 01")
        runCurrent()
        rig.links[0].drop() // before the look
        advanceTimeBy(MINUTE)
        assertEquals(2, saved.size)
        saved.clear()
        rig.links[1].say(condition)
        rig.runWatch.onRead = { rig.runWatch.onRead = {}; rig.links[1].drop(); throw IOException("dropped") }
        advanceTimeBy(MINUTE)
        assertEquals(3, rig.links.size)
        assertEquals(2, saved.size)
    }

    @Test fun readyThatOvertakesBusyCounts() = runTest {
        val rig = runningGbx()
        rig.runWatch.busy = 1
        rig.runWatch.onSend = { rig.links[0].say(ready) }
        rig.runner.startLoop()
        advanceTimeBy(MINUTE)
        assertEquals(2, saved.size)
    }

    @Test fun busyWithoutReadyIsTriedAgain() = runTest {
        val rig = runningGbx()
        rig.runWatch.busy = 1
        rig.runner.startLoop()
        advanceTimeBy(11 * MINUTE)
        assertEquals(2, saved.size)
    }

    @Test fun endDuringAFailedSyncIsHeardAtOnce() = runTest {
        val gate = CompletableDeferred<Unit>()
        val rig = runningGbx(gates = mapOf(1 to gate))
        rig.runner.startLoop()
        advanceTimeBy(MINUTE)
        rig.links[0].say("48 00")
        runCurrent()
        assertTrue(rig.runs!!.tracker.underWay.value)
        rig.links[0].drop()
        runCurrent()
        rig.links[1].say("48 01") // the sync never gets this far
        runCurrent()
        assertFalse(rig.runs.tracker.underWay.value)
    }

    @Test fun syncNowInterruptsARead() = runTest {
        val rig = runningGbx()
        var asked = false
        rig.runWatch.onRead = {
            if (!asked) {
                asked = true
                launch { rig.runner.syncNow() }
                delay(100)
            }
        }
        rig.runner.startLoop()
        advanceTimeBy(MINUTE)
        assertEquals(2, rig.looks())
        assertEquals(2, saved.size)
    }

    @Test fun damagedRunDoesNotBlockTheOthers() = runTest {
        val rig = runningGbx()
        rig.runWatch.damaged[0x47A000] = 100
        rig.runner.startLoop()
        advanceTimeBy(25 * MINUTE)
        assertEquals(listOf(false, true), saved.map { it.complete })
    }

    @Test fun looksEverySixHoursAtMostOnReconnect() = runTest {
        val rig = runningGbx()
        rig.runner.startLoop()
        advanceTimeBy(MINUTE)
        rig.links[0].drop()
        advanceTimeBy(MINUTE)
        assertEquals(1, rig.looks())
        clock.now = clock.now.plusSeconds(6 * 3600)
        rig.links[1].drop()
        advanceTimeBy(MINUTE)
        assertEquals(2, rig.looks())
    }

    private val tenMinutes = "01 00 10 00 00 00 00 00 00 00 00 00 00 00 00 00"
    private val runWalk = TimerSet(listOf(WatchTimer("run", 180), WatchTimer("", 120)), 5)
    private val runWalkTimes = "2A 05 00 03 00 00 02 00 00 00 00 00 00 00 00 00 00"

    private fun timerIo() = FakeWatchIo(
        io(GBX_100, 10).responses + mapOf(0x2A to listOf(hex(tenMinutes))),
        timerNames(),
    ).also { it.stores += listOf(0x2A, 0x44) }

    private fun timerNames() = (1..5).associate { "44 0$it" to listOf(byteArrayOf(it.toByte()) + "WORKOUT_$it".toByteArray().copyOf(18)) }

    private suspend fun TestScope.timerRig(io: FakeWatchIo = timerIo()): Rig = Rig(this, store(GBX_100), GBX_100, io)
    private suspend fun Rig.record() = store.record(id)!!
    private val Rig.timerWrites get() = io.writes.filter { it.startsWith("44") || it.startsWith("2A") }

    @Test fun namesFirstThenTimes() = runTest {
        val rig = timerRig()
        rig.runner.startLoop()
        runCurrent()
        assertTrue(rig.runner.sendTimers(runWalk))
        assertEquals(listOf("44 01", "44 02", "44 03", "44 04", "44 05", "2A 05"), rig.timerWrites.map { it.take(5) })
        assertEquals(runWalkTimes, rig.timerWrites.last())
        assertEquals(runWalk.asSent(), rig.record().snapshot.timers)
        assertTrue(rig.record().pending.isEmpty)
        assertEquals(0, rig.runner.sendingTimers.value)
    }

    @Test fun timersSentWhileAwayGoOutOnTheNextConnection() = runTest {
        val rig = timerRig()
        assertFalse(rig.runner.sendTimers(runWalk))
        assertEquals(runWalk.asSent(), rig.record().pending.timers)
        assertEquals(null, rig.record().snapshot.timers) // only what was read is said to be on the watch
        rig.runner.startLoop()
        runCurrent()
        assertEquals(runWalkTimes, rig.timerWrites.last())
        assertTrue(rig.record().pending.isEmpty)
        assertEquals(runWalk.asSent(), rig.record().snapshot.timers)
    }

    @Test fun timersBrokenOffHalfwayAreSentAgainInFull() = runTest {
        val rig = timerRig()
        rig.runner.startLoop()
        runCurrent()
        var dropped = false
        rig.io.onWrite = { if (!dropped && it.startsWith("44 02")) { dropped = true; rig.links[0].drop() } }
        assertFalse(rig.runner.sendTimers(runWalk))
        assertEquals(2, rig.timerWrites.size)
        advanceTimeBy(MINUTE)
        assertEquals(listOf("44 01", "44 02", "44 03", "44 04", "44 05", "2A 05"), rig.timerWrites.drop(2).map { it.take(5) })
        assertTrue(rig.record().pending.isEmpty)
    }

    @Test fun timersNotKeptAreNotSentOverAndOver() = runTest {
        val rig = timerRig(timerIo().also { it.stores -= 0x2A })
        rig.runner.startLoop()
        runCurrent()
        assertFalse(rig.runner.sendTimers(runWalk))
        advanceTimeBy(hour)
        assertEquals(1, rig.links.size)
        assertEquals(6, rig.timerWrites.size)
        assertEquals(runWalk.asSent(), rig.record().pending.timers)
        assertEquals(listOf(600), rig.record().snapshot.timers!!.timers.map { it.seconds }) // what it holds instead
        assertEquals(0, rig.runner.sendingTimers.value)
    }

    /** Or the screen would say that the watch refused them. */
    @Test fun timersWaitingTheirTurnAreBeingSent() = runTest {
        val rig = timerRig()
        rig.runner.startLoop()
        runCurrent()
        rig.io.onWrite = { delay(100) }
        launch { rig.runner.syncNow() }
        runCurrent()
        val send = async { rig.runner.sendTimers(runWalk) }
        runCurrent()
        assertEquals(emptyList<String>(), rig.timerWrites)
        assertEquals(1, rig.runner.sendingTimers.value)
        send.await()
        assertEquals(0, rig.runner.sendingTimers.value)
    }

    @Test fun waitingTimersCanBeCalledOff() = runTest {
        val rig = timerRig()
        rig.runner.sendTimers(runWalk)
        rig.runner.dropTimers()
        assertTrue(rig.record().pending.isEmpty)
        rig.runner.startLoop()
        runCurrent()
        assertEquals(emptyList<String>(), rig.timerWrites)
    }

    /** A waiting alarm goes out first, which takes a while; the owner can still change their mind. */
    private suspend fun TestScope.timersWaitBehindAnAlarm(meanwhile: suspend (WatchRunner) -> Unit): Rig {
        val gate = CompletableDeferred<Unit>()
        val rig = Rig(this, store(GBX_100), GBX_100, timerIo().also { it.stores += listOf(0x15, 0x16) }, writeGates = mapOf(0 to gate))
        rig.store.updateSnapshot(GBX) { it.copy(alarms = List(5) { AlarmDto(false, false, 0, 0) }) }
        rig.runner.sendTimers(runWalk)
        rig.runner.startLoop()
        runCurrent()
        rig.runner.setAlarm(2) { it.copy(enabled = true, hour = 7) } // during the sync, so sent right after it
        var done = false
        rig.io.onWrite = { if (!done && it.startsWith("16 00 00 00 00 40")) { done = true; meanwhile(rig.runner) } }
        gate.complete(Unit)
        advanceTimeBy(MINUTE)
        assertTrue(done)
        return rig
    }

    @Test fun timersCalledOffDuringAReconnectAreNotSent() = runTest {
        val rig = timersWaitBehindAnAlarm { it.dropTimers() }
        assertEquals(emptyList<String>(), rig.timerWrites)
        assertTrue(rig.record().pending.isEmpty)
    }

    @Test fun timersGoingOutOnAReconnectAreBeingSent() = runTest {
        val rig = timerRig()
        rig.runner.sendTimers(runWalk)
        val seen = mutableListOf<Int>()
        rig.io.onWrite = { if (it.startsWith("44")) seen += rig.runner.sendingTimers.value }
        rig.runner.startLoop()
        runCurrent()
        assertEquals(List(5) { 1 }, seen)
        assertEquals(0, rig.runner.sendingTimers.value)
    }

    /** Sending them again would stop a countdown started since. */
    @Test fun timersThatArrivedBeforeTheLinkDroppedAreNotSentAgain() = runTest {
        val rig = timerRig()
        rig.runner.startLoop()
        runCurrent()
        var dropped = false
        rig.io.onWrite = { if (!dropped && it.startsWith("2A")) { dropped = true; rig.links[0].drop() } }
        assertFalse(rig.runner.sendTimers(runWalk))
        advanceTimeBy(MINUTE)
        assertEquals(6, rig.timerWrites.size)
        assertTrue(rig.record().pending.isEmpty)
        assertEquals(runWalk.asSent(), rig.record().snapshot.timers)
    }

    @Test fun lastTimersSentWin() = runTest {
        val other = TimerSet(listOf(WatchTimer("STRETCH", 30)))
        val rig = timerRig()
        rig.runner.sendTimers(other)
        rig.runner.sendTimers(runWalk)
        rig.runner.startLoop()
        runCurrent()
        assertEquals(6, rig.timerWrites.size)
        // And while one is still going out.
        rig.io.onWrite = { delay(100) }
        val first = async { rig.runner.sendTimers(other) }
        delay(250)
        val second = async { rig.runner.sendTimers(runWalk) }
        first.await()
        assertTrue(second.await())
        assertEquals(runWalkTimes, rig.timerWrites.last())
        assertEquals(runWalk.asSent(), rig.record().snapshot.timers)
        assertTrue(rig.record().pending.isEmpty)
    }

    @Test fun failedSecondSendStaysWaiting() = runTest {
        val rig = timerRig()
        rig.runner.startLoop()
        runCurrent()
        rig.io.onWrite = { delay(100); if (it.startsWith("2A")) rig.links[0].drop() }
        val first = async { rig.runner.sendTimers(TimerSet(listOf(WatchTimer("STRETCH", 30)))) }
        delay(250)
        val second = async { rig.runner.sendTimers(runWalk) }
        assertFalse(first.await())
        assertFalse(second.await())
        assertEquals(runWalk.asSent(), rig.record().pending.timers)
    }

    @Test fun timerTroubleDoesNotTouchTimeSync() = runTest {
        val rig = timerRig(FakeWatchIo(timerIo().responses + mapOf(0x2A to listOf(WatchError(0x81)))))
        rig.runner.sendTimers(runWalk)
        rig.runner.startLoop()
        advanceTimeBy(hour)
        assertTrue(rig.connected)
        assertEquals(1, rig.links.size)
        assertTrue("09" in rig.io.writeClasses)
        assertEquals("synced", rig.record().snapshot.lastResult)
        assertEquals(runWalk.asSent(), rig.record().pending.timers)
    }

    @Test fun timersAreReadOnlyWhenAsked() = runTest {
        val rig = timerRig()
        rig.runner.readTimers() // no connection: nothing happens
        rig.runner.startLoop()
        runCurrent()
        assertFalse("2A" in rig.io.reads)
        rig.runner.readTimers()
        assertEquals(TimerSet(listOf(WatchTimer("WORKOUT_1", 600))), rig.record().snapshot.timers)
        assertEquals(emptyList<String>(), rig.timerWrites)
    }

    @Test fun timersGoAheadOfARunRead() = runTest {
        val rig = runningGbx(timerIo())
        var asked = false
        rig.runWatch.onRead = {
            if (!asked) {
                asked = true
                launch { rig.runner.sendTimers(runWalk) }
                delay(100)
            }
        }
        rig.runner.startLoop()
        advanceTimeBy(MINUTE)
        assertEquals(runWalkTimes, rig.timerWrites.last())
        assertEquals(2, rig.looks()) // interrupted once, then finished
        assertEquals(2, saved.size)
    }

    @Test fun mtgWritesPlainTimer() = runTest {
        uiVisible.value = true
        val watch = FakeWatchIo(io(MTG_B4000, 1).responses + mapOf(0x18 to listOf(hex("00 0A 00 00 00")))).also { it.stores += 0x18 }
        val rig = Rig(this, store(MTG_B4000), MTG_B4000, watch)
        rig.runner.appeared()
        runCurrent()
        assertTrue(rig.runner.sendTimers(TimerSet(listOf(WatchTimer("", 660)))))
        assertEquals("18 00 0B 00 00 00", watch.writes.last())
        assertEquals(660, rig.record().snapshot.timers!!.totalSeconds)
    }

    @Test fun mtgIgnoresRuns() = runTest {
        uiVisible.value = true
        val rig = Rig(this, store(MTG_B4000), MTG_B4000, io(MTG_B4000, 1), runs = runs())
        rig.runner.appeared()
        runCurrent()
        rig.links[0].say("48 00")
        advanceTimeBy(MINUTE)
        assertEquals(0, rig.looks())
        assertFalse(noLocation in rig.io.writes)
    }

    private fun goodSteps(times: Int = 9) =
        FakeBulk(*Array(times * 2) { if (it % 2 == 0) STEPS_REPLY else BulkPacket(false, STEPS_RECORD) })

    private fun TestScope.stepStore() =
        StepStore(PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "steps.preferences_pb") })

    /** A connected GBX-100 that has had its first step read. */
    private suspend fun TestScope.steppingGbx(
        io: FakeWatchIo = io(GBX_100, 10),
        newBulk: (Int) -> FakeBulk = { goodSteps() },
    ): Rig {
        val rig = Rig(this, store(GBX_100), GBX_100, io, steps = stepStore(), newBulk = newBulk)
        rig.runner.startLoop()
        runCurrent()
        assertTrue(rig.connected)
        return rig
    }

    @Test fun gbxReadsStepsAfterSync() = runTest {
        val watch = io(GBX_100, 10)
        var writesBefore = emptyList<String>()
        val rig = steppingGbx(watch) { goodSteps().also { it.beforePacket = { writesBefore = watch.writeClasses } } }
        assertTrue("09" in writesBefore)
        val data = rig.steps!!.data.first()
        assertEquals(listOf(404), data.totals.values.toList())
        assertEquals(clock.millis(), data.readAtMs)
        assertEquals(1, rig.stepsSaved)
        assertEquals(1, rig.stepReads)
    }

    private fun TestScope.statusStore() =
        StatusStore(PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "status.preferences_pb") })

    private val statusCommands = listOf("00 05 9E 01 00", "04 05 9E 01 00")

    private fun statusBulk() = statusLog(5 to 18, 392 to 3).let { FakeBulk(BulkPacket(false, it.copyOf(244)), BulkPacket(false, it.copyOfRange(244, 414))) }

    private suspend fun TestScope.statusRig(reason: Int = 1, status: StatusStore = statusStore(), newBulk: (Int) -> FakeBulk = { statusBulk() }) =
        Rig(this, store(MTG_B4000), MTG_B4000, io(MTG_B4000, reason), status = status, newBulk = newBulk)

    /** As the watch forgets what it was told has arrived. */
    @Test fun statusIsStoredBeforeTheWatchIsTold() = runTest {
        uiVisible.value = true
        val status = statusStore()
        val rig = statusRig(status = status)
        rig.runner.appeared()
        runCurrent()
        assertEquals(statusCommands, rig.bulks[0].events)
        assertEquals(listOf(false), rig.links[0].bulkReplies)
        assertEquals(1, status.data.first().windows.size)
        assertTrue(rig.connected)
    }

    @Test fun statusThatCannotBeStoredStaysOnTheWatch() = runTest {
        uiVisible.value = true
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "status.preferences_pb") }
        ds.edit { it[stringPreferencesKey("m.2026-12")] = "{" }
        val rig = statusRig(status = StatusStore(ds))
        rig.runner.appeared()
        runCurrent()
        assertEquals(listOf(statusCommands[0], "03 05 9E 01 00"), rig.bulks[0].events)
        assertTrue("goes on without it", rig.connected)
    }

    @Test fun statusOnceADayByItself() = runTest {
        val rig = statusRig(reason = 3)
        suspend fun reads(): Int {
            rig.runner.appeared()
            advanceTimeBy(5_000)
            return rig.bulks.last().events.size
        }
        assertEquals(2, reads())
        clock.now = clock.now.plusSeconds(6 * 3600)
        assertEquals(0, reads())
        clock.now = clock.now.plusSeconds(18 * 3600)
        assertEquals(2, reads())
    }

    @Test fun silentStatusDoesNotHoldUpTheConnection() = runTest {
        uiVisible.value = true
        val rig = statusRig { FakeBulk() }
        rig.runner.appeared()
        runCurrent()
        advanceTimeBy(6_000)
        assertEquals(listOf(statusCommands[0], "03 05 9E 01 00"), rig.bulks[0].events)
        assertTrue(rig.runner.syncNow())
        assertFalse(rig.runner.checkNow())
    }

    @Test fun checkNowReadsAgainAndNeedsTheWatch() = runTest {
        val rig = statusRig { FakeBulk(*List(2) { BulkPacket(false, statusLog(392 to 3)) }.toTypedArray()) }
        assertFalse(rig.runner.checkNow())
        uiVisible.value = true
        rig.runner.appeared()
        runCurrent()
        assertTrue(rig.runner.checkNow())
        assertEquals(statusCommands + statusCommands, rig.bulks[0].events)
    }

    private val opened = "1A 04 06 00 00 00"
    private val back = listOf("1A 04 04 00 00 00", "1A 04 07 00 00 00")
    private val world = listOf(opened, "1A 04 32 00 00 00", "1A 04 38 00 00 00")

    private val Rig.handWrites get() = io.writes.filter { it.startsWith("1A") }
    private suspend fun Rig.handsOut() = store.record(id)!!.snapshot.handsOut

    /** Connected, with a watch that answers when a hand has arrived. */
    private suspend fun TestScope.handRig(vararg answers: Pair<String, Any> = arrayOf("1A 04 38" to hex("04 00 00 00 00"), "1A 08 48" to hex("04 00 00 00 00"))): Rig {
        uiVisible.value = true
        val rig = Rig(this, store(MTG_B4000), MTG_B4000, io(MTG_B4000, 1).also { it.answers = mapOf(*answers) })
        rig.runner.appeared()
        runCurrent()
        return rig
    }

    private class Adjusting(val job: Job, val moves: Channel<Int>, val steps: List<HandStep>)

    private fun TestScope.adjust(rig: Rig, hand: Hand): Adjusting {
        val moves = Channel<Int>(Channel.UNLIMITED)
        val steps = mutableListOf<HandStep>()
        return Adjusting(launch { rig.runner.adjust(hand, moves) { steps += it } }, moves, steps).also { runCurrent() }
    }

    @Test fun handIsMovedAndGoesBack() = runTest {
        val rig = handRig()
        val a = adjust(rig, Hand.World)
        assertEquals(world, rig.handWrites)
        assertTrue(rig.handsOut())
        a.moves.send(-1)
        runCurrent()
        assertEquals(world + listOf("1A 04 38 9F 05 00", "1A 04 39 00 00 00"), rig.handWrites)
        assertEquals(listOf(HandStep.Moving, HandStep.Ready, HandStep.Moving, HandStep.Ready), a.steps)
        a.job.cancelAndJoin()
        assertEquals(back, rig.handWrites.takeLast(2))
        assertFalse(rig.handsOut())
        assertTrue(rig.connected)
    }

    @Test fun theDateIsThatOfTheMainDial() = runTest { // 22 December, 19:41 in Kuala Lumpur
        val rig = handRig()
        adjust(rig, Hand.Date).job.cancelAndJoin()
        assertEquals(listOf(opened, "1A 04 52 00 00 00", "1A 08 48 00 00 00 58 15 00 00") + back, rig.handWrites)
    }

    @Test fun tapsWhileItMovesAreOneMove() = runTest {
        val rig = handRig()
        val a = adjust(rig, Hand.World)
        val gate = CompletableDeferred<Unit>()
        rig.io.beforeAnswer = { gate.await() }
        listOf(1, 1, 10, -1).forEach {
            a.moves.send(it)
            runCurrent()
        }
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("1A 04 38 01 00 00", "1A 04 39 00 00 00", "1A 04 38 0A 00 00", "1A 04 39 00 00 00"), rig.handWrites.drop(3))
        a.moves.trySend(1)
        a.moves.trySend(-1)
        runCurrent()
        assertEquals("there and back is nothing", 7, rig.handWrites.size)
        a.job.cancelAndJoin()
    }

    @Test fun leavingWhileItMovesKeepsTheMove() = runTest {
        val rig = handRig()
        val a = adjust(rig, Hand.World)
        val gate = CompletableDeferred<Unit>()
        rig.io.beforeAnswer = { gate.await() }
        a.moves.send(5)
        runCurrent()
        a.job.cancel()
        runCurrent()
        assertEquals("not in the middle of it", "1A 04 38 05 00 00", rig.handWrites.last())
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("1A 04 39 00 00 00") + back, rig.handWrites.takeLast(3))
    }

    @Test fun closingTheAppPutsTheHandsBackFirst() = runTest {
        val rig = handRig()
        val a = adjust(rig, Hand.Mode)
        uiVisible.value = false
        runCurrent()
        assertEquals(back, rig.handWrites.takeLast(2))
        assertEquals("then ends the connection", "11", rig.io.writeClasses.last())
        val before = rig.io.writes.size
        a.moves.send(1)
        runCurrent()
        assertEquals("nothing moves afterwards", before, rig.io.writes.size)
        a.job.cancelAndJoin()
        assertEquals(before, rig.io.writes.size)
    }

    @Test fun lostWithAHandOutGoesBackWithTheNextConnection() = runTest {
        val rig = handRig()
        val a = adjust(rig, Hand.World)
        rig.links[0].drop()
        runCurrent()
        a.moves.send(1)
        runCurrent()
        assertEquals(HandStep.Lost, a.steps.last())
        assertEquals(world, rig.handWrites)
        assertTrue(rig.handsOut())
        rig.runner.appeared()
        runCurrent()
        assertEquals(world + back, rig.handWrites)
        assertFalse(rig.handsOut())
        rig.links[1].drop()
        rig.runner.appeared()
        runCurrent()
        assertEquals("once", world + back, rig.handWrites)
    }

    /** Seen on hardware: without a connection the watch puts its hands back by itself, and then refuses `04`. */
    @Test fun handsTheWatchPutBackItselfAreNotOut() = runTest {
        val rig = handRig()
        val a = adjust(rig, Hand.World)
        rig.links[0].drop()
        runCurrent()
        assertTrue(rig.handsOut())
        rig.io.failOnce("1A 04 04 00 00 00")
        rig.runner.appeared()
        runCurrent()
        assertFalse(rig.handsOut())
        assertTrue(rig.connected)
        a.job.cancelAndJoin()
    }

    /** Seen on hardware: a day back takes 25 s, so three of them, tapped quickly, 75 s. */
    @Test fun waitsForAHandWithAFarWayToGo() = runTest {
        val rig = handRig()
        val a = adjust(rig, Hand.Date)
        rig.io.beforeAnswer = { delay(75_000) }
        repeat(3) { a.moves.send(-720) }
        advanceTimeBy(80_000)
        runCurrent()
        assertEquals(HandStep.Ready, a.steps.last())
        assertEquals("1A 08 49 00 00 00 59 15 00 00", rig.handWrites.last())
        a.job.cancelAndJoin()
    }

    /** The mode hand may have almost a day to go back when the page opens. */
    @Test fun waitsForAHandToComeToItsPlace() = runTest {
        val rig = handRig()
        rig.io.beforeAnswer = { delay(45_000) }
        val a = adjust(rig, Hand.Mode)
        advanceTimeBy(46_000)
        runCurrent()
        assertEquals(HandStep.Ready, a.steps.last())
        a.job.cancelAndJoin()
    }

    @Test fun silentWatchGetsItsHandsBack() = runTest {
        val rig = handRig()
        rig.io.answers = emptyMap()
        val a = adjust(rig, Hand.World)
        advanceTimeBy(61_000)
        assertEquals(HandStep.Lost, a.steps.last())
        assertEquals(world + back, rig.handWrites)
        assertFalse(rig.handsOut())
        assertTrue(rig.connected)
    }

    @Test fun theWatchFindsTheLargeHands() = runTest {
        val rig = handRig("1A 04 0B" to hex("04 0C 00 00 00"))
        val a = adjust(rig, Hand.Home)
        assertEquals(listOf(HandStep.Moving, HandStep.Found), a.steps)
        assertTrue(a.job.isCompleted)
        assertEquals(listOf(opened, "1A 04 22 00 00 00", "1A 04 0B 00 00 00") + back, rig.handWrites)
    }

    @Test fun theWatchDoesNotFindTheLargeHands() = runTest {
        assertEquals(listOf(HandStep.Moving, HandStep.NotFound), adjust(handRig("1A 04 0B" to hex("04 0D 00 00 00")), Hand.Home).steps)
    }

    @Test fun noHandsWithoutAConnection() = runTest {
        val rig = Rig(this, store(MTG_B4000), MTG_B4000, io(MTG_B4000, 1))
        assertEquals(listOf(HandStep.Moving, HandStep.Lost), adjust(rig, Hand.World).steps)
        assertFalse(rig.handsOut())
        assertEquals(emptyList<String>(), rig.io.writes)
    }

    @Test fun gbxHasNoStatus() = runTest {
        val rig = Rig(this, store(GBX_100), GBX_100, io(GBX_100, 10))
        rig.runner.startLoop()
        runCurrent()
        assertEquals(emptyList<Boolean>(), rig.links[0].bulkReplies)
    }

    @Test fun mtgNeverReadsSteps() = runTest {
        uiVisible.value = true
        val rig = Rig(this, store(MTG_B4000), MTG_B4000, io(MTG_B4000, 1), steps = stepStore())
        rig.runner.appeared()
        runCurrent()
        assertTrue(rig.connected)
        rig.runner.refresh()
        rig.runner.readSteps()
        assertEquals(0, rig.stepReads)
    }

    @Test fun failedStepReadKeepsTheLink() = runTest {
        val rig = steppingGbx { FakeBulk(BulkPacket(true, hex("00 11 11 00 00 00 00")), BulkPacket(false, STEPS_RECORD.copyOf(17))) }
        advanceTimeBy(hour)
        assertTrue(rig.connected)
        assertEquals(1, rig.links.size)
        assertEquals("synced", rig.store.record(GBX)!!.snapshot.lastResult)
        assertEquals(StepData(), rig.steps!!.data.first())
        assertEquals(0, rig.stepsSaved)
        assertEquals("03 11 00 00 00", rig.bulks[0].events.last())
    }

    @Test fun historyNotUnderstoodStaysOnTheWatch() = runTest {
        val readable = hex("15 00 1A 0C 16 0B 29 94 01 00 00 0D 00 00 00 00 00 01 04 02 00 64 00")
        val raw = readable.map { it.inv() }.toByteArray()
        val rig = steppingGbx { FakeBulk(BulkPacket(true, hex("00 11 17 00 00 00 00")), BulkPacket(false, raw)) }
        assertEquals(listOf(404), rig.steps!!.data.first().totals.values.toList()) // what we did understand
        assertEquals("03 11 00 00 00", rig.bulks[0].events.last())
        assertTrue(rig.notes.toString(), rig.notes.any { "flag 1" in it && "5 bytes" in it })
    }

    @Test fun recentStepsAreNotReadAgain() = runTest {
        val rig = steppingGbx()
        clock.now = clock.now.plusSeconds(240)
        rig.runner.readSteps(300_000)
        assertEquals(1, rig.stepReads)
        clock.now = clock.now.plusSeconds(60)
        val both = List(2) { launch { rig.runner.readSteps(300_000) } }
        both.forEach { it.join() }
        assertEquals(2, rig.stepReads)
    }

    @Test fun clockSetBackStillReads() = runTest {
        val rig = steppingGbx()
        clock.now = clock.now.minusSeconds(3600)
        rig.runner.readSteps(300_000)
        assertEquals(2, rig.stepReads)
    }

    @Test fun editWaitsForSteps() = runTest {
        val gate = CompletableDeferred<Unit>()
        val watch = io(GBX_100, 10).also { it.stores += listOf(0x15, 0x16) }
        val rig = steppingGbx(watch) { goodSteps().also { it.beforePacket = { gate.await() } } }
        watch.writes.clear()
        val edit = async { rig.runner.setAlarm(2) { it.copy(enabled = true) } }
        runCurrent()
        assertEquals(emptyList<String>(), watch.writes)
        gate.complete(Unit)
        assertTrue(edit.await())
        assertEquals("04 11 00 00 00", rig.bulks[0].events.last())
        assertTrue(watch.writeClasses.contains("16"))
    }

    @Test fun refreshReadsStepsWithAutoSyncOff() = runTest {
        val rig = steppingGbx()
        rig.runner.setAutoAdjust(false)
        rig.io.writes.clear()
        clock.now = clock.now.plusSeconds(6 * 3600)
        rig.runner.refresh()
        assertEquals(emptyList<String>(), rig.io.writes)
        assertEquals(2, rig.stepReads)
    }

    @Test fun dropDuringStepsReconnects() = runTest {
        lateinit var rig: Rig
        rig = Rig(this, store(GBX_100), GBX_100, io(GBX_100, 10), steps = stepStore()) { n ->
            goodSteps().also {
                if (n == 0) it.beforePacket = {
                    rig.links[0].drop()
                    throw IOException("disconnected")
                }
            }
        }
        rig.runner.startLoop()
        runCurrent()
        assertEquals(2, rig.links.size)
        assertTrue(rig.connected)
        assertEquals(1, rig.stepsSaved)
    }

    @Test fun stepNotesShowNoBytes() = runTest {
        val notes = steppingGbx().notes.filterNot { "unexpected read" in it } // the simulated watch's own words
        assertTrue(notes.toString(), notes.any { "18 bytes" in it })
        assertFalse(notes.toString(), notes.any { Regex("[0-9A-F]{2} [0-9A-F]{2}").containsMatchIn(it) })
    }

    /** A connected GBX-100 whose writes so far have been cleared. */
    private suspend fun TestScope.connectedGbx(io: FakeWatchIo = io(GBX_100, 10)): Rig {
        val rig = Rig(this, store(GBX_100), GBX_100, io)
        rig.runner.startLoop()
        runCurrent()
        assertTrue(rig.connected)
        rig.io.writes.clear()
        return rig
    }

    private val tideRecords = mapOf(10000 to tideRecord("kelang"), 10001 to tideRecord("sydney"))
    private val kelangChosen = "2E 02 04 B6 07 10 27 00"
    private val sydneyChosen = "2E 02 04 B6 07 11 27 00"

    private suspend fun TestScope.tideRig(keeps: Boolean = true, all: Boolean = false): Rig {
        val io = FakeWatchIo(io(GBX_100, 10).responses + mapOf(0x2E to listOf(hex("02 04 B6 07 B6 07 00")))).also { if (keeps) it.stores += 0x2E }
        return Rig(this, store(GBX_100), GBX_100, io, steps = if (all) stepStore() else null, runs = if (all) runs() else null, tide = FakeTideWatch())
    }

    private val Rig.tideWrites get() = io.writes.filter { it.startsWith("2E") }
    private val Rig.tideStarts get() = tide!!.sent.count { it.startsWith("R 00 23") }
    private suspend fun Rig.tidePending() = record().pending.tide

    private fun Rig.connect(scope: TestScope) {
        runner.startLoop()
        scope.runCurrent()
    }

    @Test fun tidePortFirstThenItsNumber() = runTest {
        val rig = tideRig().also { it.connect(this) }
        rig.io.onWrite = { if (it.startsWith("2E")) assertEquals(1, rig.tide!!.records.size) }
        assertTrue(rig.runner.sendTide(10000))
        assertEquals(tideRecord("kelang").toList(), rig.tide!!.records.single().toList())
        assertEquals(listOf(kelangChosen), rig.tideWrites)
        assertEquals(TideSetting(4, 10000), rig.record().snapshot.tide)
        assertTrue(rig.record().pending.isEmpty)
        assertEquals(0, rig.runner.sendingTide.value)
    }

    @Test fun tideSentWhileAwayGoesOutOnTheNextConnection() = runTest {
        val rig = tideRig()
        assertFalse(rig.runner.sendTide(10000))
        assertEquals(10000, rig.tidePending())
        assertEquals(null, rig.record().snapshot.tide)
        rig.connect(this)
        advanceTimeBy(MINUTE)
        assertEquals(listOf(kelangChosen), rig.tideWrites)
        assertEquals(TideSetting(4, 10000), rig.record().snapshot.tide)
        assertEquals(null, rig.tidePending())
    }

    @Test fun tideLostBeforeItsNumberIsSentAgainInFull() = runTest {
        val rig = tideRig().also { it.connect(this) }
        rig.tide!!.onRequest = { if (it.startsWith("04 23") && rig.links.size == 1) rig.links[0].drop() }
        assertFalse(rig.runner.sendTide(10000))
        assertEquals(10000, rig.tidePending())
        advanceTimeBy(MINUTE)
        assertEquals(2, rig.tide.records.size)
        assertEquals(listOf(kelangChosen), rig.tideWrites)
        assertEquals(null, rig.tidePending())
    }

    @Test fun busyWatchIsAskedAgain() = runTest {
        val rig = tideRig().also { it.connect(this) }
        rig.tide!!.refusals = 2
        val send = async { rig.runner.sendTide(10000) }
        advanceTimeBy(5_000)
        assertTrue(rig.runner.tideBusy.value)
        assertEquals(1, rig.runner.sendingTide.value)
        assertTrue(rig.runner.syncNow()) // the connection is free in between
        assertEquals(1, rig.tideStarts)
        assertTrue(send.await())
        assertEquals(3, rig.tideStarts)
        assertFalse(rig.runner.tideBusy.value)
        assertEquals(TideSetting(4, 10000), rig.record().snapshot.tide)
    }

    @Test fun busyWatchIsNotAskedForEver() = runTest {
        val rig = tideRig().also { it.connect(this) }
        rig.tide!!.refusals = 6
        assertFalse(rig.runner.sendTide(10000))
        advanceTimeBy(hour)
        assertEquals(6, rig.tideStarts)
        assertEquals(1, rig.links.size)
        assertEquals(10000, rig.tidePending())
        assertFalse(rig.runner.tideBusy.value)
        assertEquals(0, rig.runner.sendingTide.value)
        rig.runner.readTide() // the owner looks at the screen again
        assertEquals(null, rig.tidePending())
        assertEquals(TideSetting(4, 10000), rig.record().snapshot.tide)
    }

    @Test fun tideCalledOffWhileTheWatchIsBusy() = runTest {
        val rig = tideRig().also { it.connect(this) }
        rig.tide!!.refusals = 1
        val send = async { rig.runner.sendTide(10000) }
        advanceTimeBy(5_000)
        rig.runner.dropTide()
        assertFalse(send.await())
        assertEquals(1, rig.tideStarts)
        assertEquals(emptyList<String>(), rig.tideWrites)
        assertFalse(rig.runner.tideBusy.value)
    }

    @Test fun refusedForAnotherReasonIsNotAskedAgain() = runTest {
        val rig = tideRig().also { it.connect(this) }
        rig.tide!!.refusals = 1
        rig.tide.reason = 1
        assertFalse(rig.runner.sendTide(10000))
        advanceTimeBy(hour)
        assertEquals(1, rig.tideStarts)
        assertEquals(1, rig.links.size)
        assertEquals(10000, rig.tidePending())
    }

    @Test fun tideNumberNotKeptStaysWaiting() = runTest {
        val rig = tideRig(keeps = false).also { it.connect(this) }
        assertFalse(rig.runner.sendTide(10000))
        advanceTimeBy(hour)
        assertEquals(1, rig.tideStarts)
        assertEquals(10000, rig.tidePending())
        assertEquals(TideSetting(4, 1974), rig.record().snapshot.tide) // what it shows instead
    }

    @Test fun lastTideSentWins() = runTest {
        val rig = tideRig().also { it.connect(this) }
        rig.tide!!.refusals = 1
        val first = async { rig.runner.sendTide(10000) }
        advanceTimeBy(5_000)
        assertTrue(rig.runner.sendTide(10001))
        assertFalse(first.await())
        assertEquals(listOf(sydneyChosen), rig.tideWrites)
        assertEquals(null, rig.tidePending())
        // And one that comes while another is going out.
        val again = async { rig.runner.sendTide(10000) }
        advanceTimeBy(500)
        assertTrue(rig.runner.sendTide(10001))
        again.await()
        assertEquals(sydneyChosen, rig.tideWrites.last())
        assertEquals(TideSetting(4, 10001), rig.record().snapshot.tide)
        assertEquals(null, rig.tidePending())
    }

    @Test fun tideAlreadyThereIsNotSentAgain() = runTest {
        val rig = tideRig().also { it.connect(this) }
        rig.runner.sendTide(10000)
        assertTrue(rig.runner.sendTide(10000))
        assertEquals(1, rig.tideStarts)
        assertEquals(null, rig.tidePending())
    }

    @Test fun portWeNoLongerHaveStopsWaiting() = runTest {
        val rig = tideRig().also { it.connect(this) }
        assertFalse(rig.runner.sendTide(12345))
        assertEquals(null, rig.tidePending())
        assertEquals(0, rig.tideStarts)
    }

    @Test fun tideIsRead() = runTest {
        val rig = tideRig()
        rig.runner.readTide()
        assertEquals(null, rig.record().snapshot.tide)
        rig.connect(this)
        rig.runner.readTide()
        assertEquals(TideSetting(4, 1974), rig.record().snapshot.tide)
    }

    @Test fun mtgIsNotAskedForTides() = runTest {
        val rig = Rig(this, store(MTG_B4000), MTG_B4000, io(MTG_B4000, 1), tide = FakeTideWatch())
        assertFalse(rig.runner.sendTide(10000))
        assertTrue(rig.record().pending.isEmpty)
    }

    /** Once the watch takes it, "busy" and the offer to call it off must go. */
    @Test fun acceptedAfterBusyIsNoLongerBusy() = runTest {
        val rig = tideRig().also { it.connect(this) }
        rig.tide!!.refusals = 1
        val send = async { rig.runner.sendTide(10000) }
        advanceTimeBy(10_500) // in the middle of the second attempt
        assertEquals(2, rig.tideStarts)
        assertEquals(0, rig.tide.records.size)
        assertFalse(rig.runner.tideBusy.value)
        assertEquals(1, rig.runner.sendingTide.value)
        assertTrue(send.await())
    }

    @Test fun tideCalledOffDuringTheTransferIsNotChosen() = runTest {
        val rig = tideRig().also { it.connect(this) }
        val send = async { rig.runner.sendTide(10000) }
        advanceTimeBy(500)
        assertEquals(1, rig.tideStarts)
        rig.runner.dropTide()
        assertFalse(send.await())
        assertEquals(emptyList<String>(), rig.tideWrites)
        assertEquals(null, rig.tidePending())
    }

    @Test fun tideStepsAndRunsOnOneConnection() = runTest {
        val rig = tideRig(all = true)
        rig.runner.sendTide(10000)
        rig.connect(this)
        advanceTimeBy(MINUTE)
        assertEquals(1, rig.links.size)
        assertEquals(1, rig.stepsSaved)
        assertEquals(2, saved.size)
        assertEquals(null, rig.tidePending())
        rig.links[0].drop()
        advanceTimeBy(MINUTE)
        assertEquals(2, rig.links.size)
    }

    // An invented profile: 123 cm, 45 kg, 1901-02-03.
    private val profile = "00 DC FE BA FF FE E6 FD FC"

    private fun settingsIo(keeps: Boolean = true) = FakeWatchIo(
        io(GBX_100, 10).responses + mapOf(
            0x13 to listOf(hex("06 00 00 00 00 00 00 00 00 01 02")),
            0x40 to listOf(hex("0D 0A 00 F7 00")),
            0x43 to listOf(hex("10 27 00 00 00 E8 03 00 58 02 00 00 00 00")),
            0x45 to listOf(hex(profile)),
        ),
    ).also { if (keeps) it.stores += listOf(0x13, 0x40, 0x43, 0x45) }

    private suspend fun TestScope.settingsRig(io: FakeWatchIo = settingsIo()): Rig = Rig(this, store(GBX_100), GBX_100, io).also { rig ->
        rig.store.updateSnapshot(GBX) { it.copy(settings = mapOf(Setting.HOUR_24 to 0, Setting.AUTO_LIGHT to 0, Setting.AUTO_LAP to 1)) }
    }
    private fun Rig.writesOf(cls: String) = io.writes.filter { it.startsWith(cls) }

    @Test fun settingGoesOutAtOnce() = runTest {
        val rig = settingsRig().also { it.connect(this) }
        rig.runner.changeSetting(Setting.HOUR_24) { 1 }
        assertEquals(listOf("13 07 00 00 00 00 00 00 00 00 01 02"), rig.writesOf("13"))
        assertEquals(1, rig.record().snapshot.settings[Setting.HOUR_24])
        assertEquals("what came with it", 2, rig.record().snapshot.settings[Setting.SCREEN_OFF_HOUR])
        assertTrue(rig.record().pending.isEmpty)
        assertEquals(emptySet<Setting>(), rig.runner.notKept.value)
    }

    @Test fun settingsChangedWhileAwayGoOutTogetherOnTheNextConnection() = runTest {
        val rig = settingsRig()
        rig.runner.changeSetting(Setting.HOUR_24) { 1 }
        rig.runner.changeSetting(Setting.AUTO_LIGHT) { 1 }
        rig.runner.changeSetting(Setting.AUTO_LAP) { 0 }
        assertEquals(mapOf(Setting.HOUR_24 to 1, Setting.AUTO_LIGHT to 1, Setting.AUTO_LAP to 0), rig.record().pending.settings)
        rig.connect(this)
        assertEquals(listOf("13 03 00 00 00 00 00 00 00 00 01 02"), rig.writesOf("13"))
        assertEquals(listOf("40 0C 0A 00 F7 00"), rig.writesOf("40"))
        assertTrue(rig.record().pending.isEmpty)
        assertEquals(1, rig.record().snapshot.settings[Setting.AUTO_LIGHT])
    }

    @Test fun whatWasChangedOnTheWatchMeanwhileSurvives() = runTest {
        val rig = settingsRig().also { it.connect(this) }
        rig.runner.readSettings(listOf(Setting.HOUR_24))
        rig.links.last().write(hex("13 02 01 00 00 00 00 00 00 00 01 02")) // by hand: light on, 3 s
        rig.runner.changeSetting(Setting.HOUR_24) { 1 }
        assertEquals("13 03 01 00 00 00 00 00 00 00 01 02", rig.writesOf("13").last())
        assertEquals(1, rig.record().snapshot.settings[Setting.LONG_LIGHT])
    }

    @Test fun quickTapsAllCount() = runTest {
        val rig = settingsRig().also { it.connect(this) }
        rig.runner.readSettings(listOf(Setting.STEP_GOAL))
        repeat(3) { launch { rig.runner.changeSetting(Setting.STEP_GOAL) { it + 1000 } } }
        advanceTimeBy(MINUTE)
        assertEquals(13_000, rig.record().snapshot.settings[Setting.STEP_GOAL])
        assertTrue(rig.record().pending.isEmpty)
    }

    @Test fun nothingToChangeFromIsLeftAlone() = runTest {
        val rig = settingsRig()
        rig.runner.changeSetting(Setting.STEP_GOAL) { it + 1000 }
        assertTrue(rig.record().pending.isEmpty)
    }

    @Test fun settingNotKeptIsGivenUpAndTold() = runTest {
        val rig = settingsRig(settingsIo(keeps = false)).also { it.connect(this) }
        rig.runner.changeSetting(Setting.HOUR_24) { 1 }
        assertTrue(rig.record().pending.isEmpty)
        assertEquals(0, rig.record().snapshot.settings[Setting.HOUR_24])
        assertEquals(setOf(Setting.HOUR_24), rig.runner.notKept.value)
        rig.io.stores += 0x13
        rig.runner.changeSetting(Setting.HOUR_24) { 1 }
        assertEquals(emptySet<Setting>(), rig.runner.notKept.value)
    }

    @Test fun settingNotKeptIsToldBeforeItStopsWaiting() = runTest {
        val rig = settingsRig(settingsIo(keeps = false)).also { it.connect(this) }
        var waited = false
        val told = mutableListOf<Set<Setting>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            rig.store.watches.collect { all ->
                val waits = all.single().pending.settings.isNotEmpty()
                if (waited && !waits) told += rig.runner.notKept.value
                waited = waits
            }
        }
        rig.runner.changeSetting(Setting.HOUR_24) { 1 }
        assertEquals(listOf(setOf(Setting.HOUR_24)), told) // or else it looks saved for a moment
    }

    @Test fun refusedSettingIsGivenUpAndKeepsTheLink() = runTest {
        val rig = settingsRig().also { it.connect(this) }
        rig.io.failOnce("13 07 00 00 00 00 00 00 00 00 01 02")
        rig.runner.changeSetting(Setting.HOUR_24) { 1 }
        assertTrue(rig.record().pending.isEmpty)
        assertEquals(0, rig.record().snapshot.settings[Setting.HOUR_24])
        assertEquals(setOf(Setting.HOUR_24), rig.runner.notKept.value)
        assertTrue(rig.connected)
        assertEquals(1, rig.links.size)
    }

    @Test fun settingLostWithTheLinkIsSentAgain() = runTest {
        val rig = settingsRig().also { it.connect(this) }
        rig.io.onWrite = { if (it.startsWith("13")) rig.links[0].drop() }
        rig.runner.changeSetting(Setting.HOUR_24) { 1 }
        assertEquals(mapOf(Setting.HOUR_24 to 1), rig.record().pending.settings)
        runCurrent()
        assertTrue(rig.record().pending.isEmpty)
        assertEquals(1, rig.record().snapshot.settings[Setting.HOUR_24])
    }

    @Test fun settingWithoutAnAnswerIsSentAgainOnTheSameConnection() = runTest {
        val basic = hex("06 00 00 00 00 00 00 00 00 01 02")
        val io = FakeWatchIo(settingsIo().responses + mapOf(0x13 to listOf(WatchTimeout(), WatchTimeout(), basic))).also { it.stores += 0x13 }
        val rig = settingsRig(io).also { it.connect(this) }
        rig.runner.changeSetting(Setting.HOUR_24) { 1 }
        assertEquals(mapOf(Setting.HOUR_24 to 1), rig.record().pending.settings)
        advanceTimeBy(3 * MINUTE)
        assertTrue(rig.record().pending.isEmpty)
        assertEquals(1, rig.record().snapshot.settings[Setting.HOUR_24])
        assertEquals(1, rig.links.size)
        val reads = io.reads.size
        advanceTimeBy(10 * MINUTE)
        assertEquals("then it leaves the watch alone", reads, io.reads.size)
    }

    @Test fun readingSendsWhatWaits() = runTest {
        val rig = settingsRig().also { it.connect(this) }
        rig.store.updatePending(GBX) { it.copy(settings = mapOf(Setting.AUTO_PAUSE to 1)) }
        rig.runner.readSettings(listOf(Setting.STEP_GOAL))
        assertEquals(listOf("40 0F 0A 00 F7 00"), rig.writesOf("40"))
        assertEquals(10_000, rig.record().snapshot.settings[Setting.STEP_GOAL])
        assertTrue(rig.record().pending.isEmpty)
    }

    @Test fun mtgHasNoSettings() = runTest {
        val rig = Rig(this, store(MTG_B4000), MTG_B4000, io(MTG_B4000, 1))
        rig.runner.changeSetting(Setting.HOUR_24) { 1 }
        rig.runner.readSettings(listOf(Setting.HOUR_24))
        assertTrue(rig.record().pending.isEmpty)
    }

    /** As the owner's watch did on 2026-12-23: it takes a change without a word, but does not keep it. */
    private suspend fun TestScope.openSettings(rig: Rig, vararg classes: Int) {
        rig.links[0].say("3D 11 02 02 01 00 03 00 2F 28 00 28 00 28 00 FA 00")
        rig.io.stores -= classes.toSet()
        runCurrent()
    }

    private fun TestScope.leaveSettings(rig: Rig, vararg classes: Int) {
        rig.io.stores += classes.toSet()
        rig.links[0].say("3D 01 02 02 01 00 03 00 2F 28 00 28 00 28 00 FA 00")
        advanceTimeBy(5_000)
    }

    @Test fun settingWaitsUntilTheWatchLeavesItsOwnSettings() = runTest {
        val rig = settingsRig().also { it.connect(this) }
        openSettings(rig, 0x13)
        assertTrue(rig.runner.watchBusy.value)
        rig.runner.changeSetting(Setting.HOUR_24) { 1 }
        assertEquals(mapOf(Setting.HOUR_24 to 1), rig.record().pending.settings)
        assertEquals(emptySet<Setting>(), rig.runner.notKept.value)
        advanceTimeBy(MINUTE)
        assertEquals("no use trying meanwhile", 1, rig.writesOf("13").size)
        leaveSettings(rig, 0x13)
        assertFalse(rig.runner.watchBusy.value)
        assertTrue(rig.record().pending.isEmpty)
        assertEquals(1, rig.record().snapshot.settings[Setting.HOUR_24])
    }

    @Test fun profileWaitsUntilTheWatchLeavesItsOwnSettings() = runTest {
        val rig = settingsRig().also { it.connect(this) }
        openSettings(rig, 0x45)
        rig.store.updatePerson { it!!.copy(heightMm = 1240) }
        runCurrent()
        assertFalse(rig.runner.profileNotKept.value)
        assertEquals(123, rig.record().snapshot.profile!!.height)
        leaveSettings(rig, 0x45)
        assertEquals(124, rig.record().snapshot.profile!!.height)
    }

    @Test fun profileChangedInTheWatchsSettingsIsTakenOverWhenTheyAreLeft() = runTest {
        val rig = settingsRig().also { it.connect(this) }
        openSettings(rig)
        rig.links[0].write(hex("45 00 DB FE BA FF FE E6 FD FC"))
        advanceTimeBy(MINUTE)
        assertEquals(1230, rig.person()!!.heightMm)
        leaveSettings(rig)
        assertEquals(1240, rig.person()!!.heightMm)
    }

    @Test fun aDroppedWatchIsNoLongerBusy() = runTest {
        val rig = settingsRig().also { it.connect(this) }
        openSettings(rig)
        rig.links[0].drop()
        runCurrent()
        assertTrue(rig.connected)
        assertFalse(rig.runner.watchBusy.value)
    }

    private val ada = Person(female = false, rightWrist = false, heightMm = 1230, weightG = 45_000, year = 1901, month = 2, day = 3)
    private suspend fun Rig.person() = store.person.first()

    @Test fun firstWatchFillsTheProfile() = runTest {
        val rig = settingsRig().also { it.connect(this) }
        assertEquals(ada, rig.person())
        assertEquals(123, rig.record().snapshot.profile!!.height)
        assertEquals(emptyList<String>(), rig.writesOf("45"))
    }

    @Test fun profileChangedInTheAppGoesOutAtOnce() = runTest {
        val rig = settingsRig().also { it.connect(this) }
        rig.store.updatePerson { it!!.copy(heightMm = 1240) }
        runCurrent()
        assertEquals(listOf("45 00 DB FE BA FF FE E6 FD FC"), rig.writesOf("45"))
        assertEquals(124, rig.record().snapshot.profile!!.height)
        assertFalse(rig.runner.profileNotKept.value)
    }

    @Test fun newWatchGetsTheProfile() = runTest {
        val rig = settingsRig()
        rig.store.updatePerson { ada.copy(weightG = 46_000) }
        rig.connect(this)
        assertEquals(listOf("45 00 DC FE B9 FF FE E6 FD FC"), rig.writesOf("45"))
        assertEquals(46_000, rig.person()!!.weightG)
    }

    @Test fun profileChangedOnTheWatchIsTakenOver() = runTest {
        val rig = settingsRig().also { it.connect(this) }
        rig.links[0].write(hex("45 00 DB FE BA FF FE E6 FD FC"))
        rig.runner.syncProfile()
        assertEquals(1240, rig.person()!!.heightMm)
        assertEquals("only what was done by hand", 1, rig.writesOf("45").size)
    }

    @Test fun profileNotKeptIsTold() = runTest {
        val rig = settingsRig(settingsIo(keeps = false)).also { it.connect(this) }
        rig.store.updatePerson { it!!.copy(heightMm = 1240) }
        runCurrent()
        assertTrue(rig.runner.profileNotKept.value)
        assertEquals(1, rig.writesOf("45").size)
        assertEquals("the app keeps it", 1240, rig.person()!!.heightMm)
        assertEquals(123, rig.record().snapshot.profile!!.height)
    }

    @Test fun profileWithoutAnAnswerIsTriedAgain() = runTest {
        val io = FakeWatchIo(settingsIo().responses + mapOf(0x45 to listOf(WatchTimeout(), hex(profile))))
        val rig = settingsRig(io).also { it.connect(this) }
        assertEquals(null, rig.person())
        advanceTimeBy(MINUTE)
        assertEquals(ada, rig.person())
        assertEquals(1, rig.links.size)
    }

    @Test fun poundsAreNotTouchedByConnecting() = runTest {
        val rig = settingsRig(FakeWatchIo(settingsIo().responses + mapOf(0x45 to listOf(hex("08 DC FE FF FE FE E6 FD FC")))))
        rig.connect(this)
        assertEquals(45_359, rig.person()!!.weightG)
        assertEquals(emptyList<String>(), rig.writesOf("45"))
    }

    @Test fun changedOnTheWatchAfterALinkLostWhileSending() = runTest {
        val rig = settingsRig().also { it.connect(this) }
        rig.io.onWrite = {
            if (it.startsWith("45")) {
                rig.links[0].drop()
                rig.io.onWrite = {}
                rig.io.write(hex("45 00 CF FE BA FF FE E6 FD FC")) // 130 by hand, before the next connection
            }
        }
        rig.store.updatePerson { it!!.copy(heightMm = 1240) }
        runCurrent()
        assertEquals(2, rig.links.size)
        assertEquals(1300, rig.person()!!.heightMm)
        assertEquals("45 00 CF FE BA FF FE E6 FD FC", rig.writesOf("45").last())
    }

    @Test fun aFailedBluetoothOperationIsTriedAgain() = runTest {
        val basic = hex("06 00 00 00 00 00 00 00 00 01 02")
        val io = FakeWatchIo(settingsIo().responses + mapOf(0x13 to listOf(IOException("gatt operation not started"), basic))).also { it.stores += 0x13 }
        val rig = settingsRig(io).also { it.connect(this) }
        rig.runner.changeSetting(Setting.HOUR_24) { 1 }
        advanceTimeBy(MINUTE)
        assertTrue(rig.record().pending.isEmpty)
    }

    @Test fun aWatchThatNeverAnswersIsAskedLessAndLess() = runTest {
        val rig = settingsRig(FakeWatchIo(settingsIo().responses + mapOf(0x45 to listOf(WatchTimeout())))).also { it.connect(this) }
        advanceTimeBy(hour)
        val first = rig.io.reads.count { it == "45" }
        assertTrue("$first", first in 4..10)
        advanceTimeBy(hour)
        assertTrue(rig.io.reads.count { it == "45" } - first <= 4)
    }

    @Test fun anUnreadableProfileIsNotAskedForAgain() = runTest {
        val rig = settingsRig(FakeWatchIo(settingsIo().responses + mapOf(0x45 to listOf(ByteArray(9))))).also { it.connect(this) }
        advanceTimeBy(hour)
        assertEquals(1, rig.io.reads.count { it == "45" })
    }

    @Test fun refusalOfAProfileIsForgottenWithTheConnection() = runTest {
        val rig = settingsRig(settingsIo(keeps = false)).also { it.connect(this) }
        rig.store.updatePerson { it!!.copy(heightMm = 1240) }
        runCurrent()
        assertTrue(rig.runner.profileNotKept.value)
        rig.runner.stop()
        runCurrent()
        assertFalse(rig.runner.profileNotKept.value)
    }

    @Test fun settingsClosedWhileASettingIsSentStillCountAsOpen() = runTest {
        val rig = settingsRig().also { it.connect(this) }
        openSettings(rig, 0x13)
        rig.io.onWrite = { if (it.startsWith("13")) { rig.links[0].say(ready); delay(1) } }
        rig.runner.changeSetting(Setting.HOUR_24) { 1 }
        assertEquals(emptySet<Setting>(), rig.runner.notKept.value)
        rig.io.stores += 0x13
        advanceTimeBy(MINUTE)
        assertEquals(1, rig.record().snapshot.settings[Setting.HOUR_24])
    }

    @Test fun unitsAndBackKeepTheExactHeight() = runTest {
        val rig = settingsRig().also { it.connect(this) }
        assertEquals(true, rig.runner.changeUnits { it.withFeet(true) })
        assertEquals(48, rig.record().snapshot.profile!!.height)
        assertEquals(true, rig.runner.changeUnits { it.withFeet(false) })
        assertEquals(123, rig.record().snapshot.profile!!.height)
        assertEquals(ada, rig.person())
    }

    @Test fun unitsChangedTogetherGoOutOneAfterTheOther() = runTest {
        val rig = settingsRig().also { it.connect(this) }
        val changes = listOf<(Profile) -> Profile>({ it.withFeet(true) }, { it.withPounds(true) }, { it.copy(joules = true) })
        assertEquals(listOf(true, true, true), changes.map { async { rig.runner.changeUnits(it) } }.awaitAll())
        val p = rig.record().snapshot.profile!!
        assertEquals(listOf(true, true, true), listOf(p.feet, p.pounds, p.joules))
        assertEquals(ada, rig.person())
    }

    @Test fun unitsNeedTheWatch() = runTest {
        assertEquals(null, settingsRig().runner.changeUnits { it.withFeet(true) })
    }

    private suspend fun TestScope.leavesAlone(bytes: ByteArray) {
        val rig = settingsRig(FakeWatchIo(settingsIo().responses + mapOf(0x45 to listOf(bytes)))).also { it.connect(this) }
        rig.runner.changeUnits { it.withFeet(true) }
        assertEquals(emptyList<String>(), rig.writesOf("45"))
        assertEquals(null, rig.person())
        assertTrue(rig.connected)
    }

    @Test fun emptyProfileIsLeftAlone() = runTest { leavesAlone(hex("00 FF FF FF FF FF FF FF FF")) }

    @Test fun unreadableProfileIsLeftAlone() = runTest { leavesAlone(ByteArray(9)) }

    @Test fun profileIsNotInTheNotes() = runTest {
        val rig = settingsRig().also { it.connect(this) }
        rig.store.updatePerson { it!!.copy(heightMm = 1240) }
        runCurrent()
        assertEquals(emptyList<String>(), rig.notes.filter { "124" in it || "123" in it || "1901" in it })
    }

    @Test fun forgettingAWatchKeepsTheProfile() = runTest {
        val rig = settingsRig().also { it.connect(this) }
        rig.store.clearWatch(GBX)
        assertEquals(ada, rig.person())
    }

    @Test fun mtgIsNotAskedForAProfile() = runTest {
        val rig = Rig(this, store(MTG_B4000), MTG_B4000, io(MTG_B4000, 1))
        rig.store.updatePerson { ada }
        uiVisible.value = true
        rig.runner.startLoop()
        runCurrent()
        assertTrue(rig.connected)
        rig.runner.syncProfile()
        assertEquals(emptyList<String>(), rig.io.reads.filter { it == "45" })
    }

    private val every = "13 40 43 2F 2E 3E 3F 3D 42"
    private fun fullIo() = FakeWatchIo(
        settingsIo().responses + mapOf(0x2F to listOf(hex("0C 04 00 14 00")), 0x2E to listOf(hex("02 04 B6 07 C2 30 00")),
            0x3E to listOf(hex("00 01 02 03 04 05 07 00 09")), 0x3F to listOf(hex("00 3C 00 00 1E 00 00 64 00 00 64 00")),
            0x3D to listOf(hex(messageSettings)), 0x42 to listOf(hex("0A FF 1F FF 1F"))),
    ).also { it.stores += every.split(" ").map { c -> c.toInt(16) } + 0x45 }

    private suspend fun TestScope.freshRig(io: FakeWatchIo = fullIo()): Rig = Rig(this, store(GBX_100), GBX_100, io)

    @Test fun firstWatchFillsTheAppsSettings() = runTest {
        val rig = freshRig().also { it.connect(this) }
        assertEquals(GBX_100.settings, rig.store.settings.first().keys)
        assertEquals(10_000, rig.store.settings.first()[Setting.STEP_GOAL])
        assertEquals(BodyUnits(feet = false, pounds = false, joules = false), rig.store.units.first())
        assertEquals(emptyList<String>(), every.split(" ").flatMap { rig.writesOf(it) })
    }

    /** What the owner told the app about themselves, before any watch. */
    private suspend fun WatchStore.setUp(person: Person, units: BodyUnits, settings: Map<Setting, Int>) = tell(GBX.copy(n = 9), units, settings) { person }

    /** The page after pairing: the watch had 123 cm and 45 kg. */
    @Test fun whatTheOwnerTellsGoesToTheWatch() = runTest {
        val rig = freshRig().also { it.connect(this) }
        rig.io.writes.clear()
        val held = rig.record().snapshot.profile!!
        rig.store.tell(GBX, BodyUnits(feet = true, pounds = true, joules = false), mapOf(Setting.STEP_GOAL to 8000, Setting.MILES to 1)) { p ->
            p!!.edited(held, held.copy(height = 130))
        }
        rig.runner.syncProfile()
        rig.runner.readSettings(listOf(Setting.STEP_GOAL, Setting.MILES))
        val p = rig.record().snapshot.profile!!
        assertEquals(listOf(true, true, 51, 99), listOf(p.feet, p.pounds, p.height, p.weight))
        assertEquals(1300, rig.person()!!.heightMm)
        assertEquals("not rounded", 45_000, rig.person()!!.weightG)
        assertEquals(8000, rig.record().snapshot.settings[Setting.STEP_GOAL])
        assertEquals(listOf("2F 0C 04 00 16 00"), rig.writesOf("2F"))
        assertEquals("the others were not asked for", emptyList<String>(), rig.writesOf("13") + rig.writesOf("40"))
        assertTrue(rig.record().pending.isEmpty)
        assertEquals(BodyUnits(feet = true, pounds = true, joules = false), rig.store.units.first())
        assertEquals(8000, rig.store.settings.first()[Setting.STEP_GOAL])
    }

    @Test fun whatIsToldOutOfRangeGoesOutLater() = runTest {
        val rig = freshRig()
        rig.store.tell(GBX, BodyUnits(feet = true, pounds = true, joules = false), mapOf(Setting.HOUR_24 to 1)) { ada }
        rig.connect(this)
        assertEquals(listOf("13 07 00 00 00 00 00 00 00 00 01 02"), rig.writesOf("13"))
        val p = rig.record().snapshot.profile!!
        assertEquals(listOf(true, true, 48, 99), listOf(p.feet, p.pounds, p.height, p.weight))
    }

    @Test fun newWatchGetsWhatTheAppHas() = runTest {
        val rig = freshRig()
        rig.store.setUp(ada, BodyUnits(feet = true, pounds = true, joules = false), mapOf(Setting.HOUR_24 to 1, Setting.STEP_GOAL to 8000, Setting.MILES to 1))
        rig.store.setDevice(GBX, "new", 1)
        rig.store.giveSettings(GBX)
        rig.connect(this)
        assertEquals(listOf("13 07 00 00 00 00 00 00 00 00 01 02"), rig.writesOf("13"))
        assertEquals(listOf("43 40 1F 00 00 00 E8 03 00 58 02 00 00 00 00"), rig.writesOf("43"))
        assertEquals(listOf("2F 0C 04 00 16 00"), rig.writesOf("2F"))
        assertEquals(emptyList<String>(), rig.writesOf("40"))
        val p = rig.record().snapshot.profile!!
        assertEquals(listOf(true, true, 48, 99), listOf(p.feet, p.pounds, p.height, p.weight))
        assertEquals("what the app did not know comes from the watch", 2, rig.store.settings.first()[Setting.SCREEN_OFF_HOUR])
        assertEquals(ada, rig.person())
        assertTrue(rig.record().pending.isEmpty)
    }

    @Test fun settingsLeftOnTheWatchAreTakenOver() = runTest {
        val rig = freshRig().also { it.connect(this) }
        openSettings(rig)
        rig.links[0].write(hex("13 02 00 00 00 00 00 00 00 00 01 02")) // auto light on, by hand
        leaveSettings(rig)
        advanceTimeBy(MINUTE)
        assertEquals(1, rig.record().snapshot.settings[Setting.AUTO_LIGHT])
        assertEquals(1, rig.store.settings.first()[Setting.AUTO_LIGHT])
        assertEquals("not undone", 1, rig.writesOf("13").size)
    }

    @Test fun oneUnreadableMessageDoesNotStopTheOthers() = runTest {
        val rig = freshRig(FakeWatchIo(fullIo().responses + mapOf(0x40 to listOf(WatchError(0x81))))).also { it.connect(this) }
        val known = rig.store.settings.first().keys
        assertFalse(Setting.AUTO_LAP in known)
        assertTrue(Setting.STEP_GOAL in known && Setting.TIDE_FEET in known)
    }

    @Test fun anotherWatchsOwnValuesDoNotReplaceTheAppsCopy() = runTest {
        val s = store(GBX_100)
        s.takeSettings(GBX, mapOf(Setting.HOUR_24 to 0))
        s.setUp(ada, BodyUnits(false, false, false), mapOf(Setting.HOUR_24 to 1))
        s.clearWatch(GBX)
        s.setDevice(GBX, "new", 1)
        s.takeSettings(GBX, mapOf(Setting.HOUR_24 to 0)) // first seen, not changed
        assertEquals(1, s.settings.first()[Setting.HOUR_24])
        s.takeSettings(GBX, mapOf(Setting.HOUR_24 to 1))
        s.takeSettings(GBX, mapOf(Setting.HOUR_24 to 0)) // changed
        assertEquals(0, s.settings.first()[Setting.HOUR_24])
    }

    @Test fun unitsChangedOnAWatchAreForTheNextOne() = runTest {
        val rig = freshRig().also { it.connect(this) }
        rig.runner.changeUnits { it.withFeet(true) }
        assertEquals(BodyUnits(feet = true, pounds = false, joules = false), rig.store.units.first())
    }

    @Test fun appsChangeSurvivesAnInterruptedWrite() = runTest {
        val s = store(GBX_100)
        s.updatePerson { ada }
        val watch = hex(profile).let { decodeProfile(it)!! }
        s.mergePerson(GBX, watch) // both 45 kg
        s.updatePerson { it!!.copy(weightG = 50_000) }
        assertEquals(50, s.mergePerson(GBX, watch.copy(weight = 46))!!.weight) // set by hand; ours is lost on the way
        assertEquals(50, s.mergePerson(GBX, watch.copy(weight = 46))!!.weight)
        assertEquals(50_000, s.person.first()!!.weightG)
        s.updatePerson { it!!.copy(weightG = 52_000) } // the last one did arrive
        assertEquals(52, s.mergePerson(GBX, watch.copy(weight = 50))!!.weight)
        assertEquals("lost again", 52, s.mergePerson(GBX, watch.copy(weight = 50))!!.weight)
    }

    @Test fun newWatchWithItsSettingsOpenGetsTheUnitsLater() = runTest {
        val rig = freshRig()
        rig.store.setUp(ada, BodyUnits(feet = true, pounds = true, joules = false), emptyMap())
        rig.store.giveSettings(GBX)
        rig.io.stores -= 0x45
        rig.connect(this)
        openSettings(rig, 0x45)
        assertFalse(rig.record().snapshot.profile!!.feet)
        leaveSettings(rig, 0x45)
        advanceTimeBy(MINUTE)
        val p = rig.record().snapshot.profile!!
        assertEquals(listOf(true, true, 48, 99), listOf(p.feet, p.pounds, p.height, p.weight))
        rig.runner.changeUnits { it.withFeet(false) }
        assertFalse("the app's first choice does not come back", rig.record().snapshot.profile!!.feet)
        assertEquals(123, rig.record().snapshot.profile!!.height)
    }

    @Test fun settingsLeftDuringALongReadAreStillLookedAt() = runTest {
        val rig = Rig(this, store(GBX_100), GBX_100, fullIo(), steps = stepStore(), runs = runs())
        rig.runner.startLoop()
        rig.links.also { runCurrent() }[0].say(paused)
        runCurrent()
        rig.io.write(hex("45 00 DB FE BA FF FE E6 FD FC"))
        rig.links[0].say(ready)
        advanceTimeBy(5 * MINUTE)
        assertEquals(1240, rig.person()!!.heightMm)
    }

    @Test fun changeStillWaitingSurvivesPairingAgain() = runTest {
        val s = store(GBX_100)
        s.takeSettings(GBX, mapOf(Setting.STEP_GOAL to 10_000))
        s.updatePending(GBX) { it.copy(settings = mapOf(Setting.STEP_GOAL to 12_000)) }
        s.clearWatch(GBX)
        s.setDevice(GBX, "again", 2)
        s.giveSettings(GBX)
        assertEquals(12_000, s.record(GBX)!!.pending.settings[Setting.STEP_GOAL])
    }

    @Test fun settingWaitsWhenTheWatchCannotBeRead() = runTest {
        val basic = hex("06 00 00 00 00 00 00 00 00 01 02")
        val io = FakeWatchIo(settingsIo().responses + mapOf(0x13 to listOf(WatchError(0x81), WatchError(0x81), basic))).also { it.stores += 0x40 }
        val rig = settingsRig(io)
        rig.runner.changeSetting(Setting.HOUR_24) { 1 }
        rig.runner.changeSetting(Setting.AUTO_LAP) { 0 }
        rig.connect(this)
        assertEquals(mapOf(Setting.HOUR_24 to 1), rig.record().pending.settings)
        assertEquals("the others go out", 1, rig.writesOf("40").size)
        assertEquals(emptySet<Setting>(), rig.runner.notKept.value)
        rig.io.stores += 0x13
        rig.links[0].drop()
        runCurrent()
        assertTrue(rig.record().pending.isEmpty)
    }

    @Test fun quickTapsGoOutAsOne() = runTest {
        val rig = freshRig().also { it.connect(this) }
        advanceTimeBy(MINUTE)
        repeat(5) {
            launch { rig.runner.changeSetting(Setting.STEP_GOAL, settleMs = 800) { it + 1000 } }
            advanceTimeBy(300)
            assertEquals("shown at once", 11_000 + it * 1000, rig.record().pending.settings[Setting.STEP_GOAL])
        }
        advanceTimeBy(MINUTE)
        assertEquals(listOf("43 98 3A 00 00 00 E8 03 00 58 02 00 00 00 00"), rig.writesOf("43"))
        assertTrue(rig.record().pending.isEmpty)
    }

    @Test fun runFaceIsChangedByItself() = runTest {
        val rig = freshRig().also { it.connect(this) }
        advanceTimeBy(MINUTE)
        rig.runner.changeSetting(Setting.FACE_9) { 11 }
        rig.runner.changeSetting(Setting.CALORIES_ALERT) { 2 }
        assertEquals(listOf("3E 00 01 02 03 04 05 07 00 0B"), rig.writesOf("3E"))
        assertEquals(listOf("3F 00 3C 00 00 1E 00 02 64 00 00 64 00"), rig.writesOf("3F"))
    }

    private suspend fun TestScope.alarmRig(): Rig = freshRig(fullIo().also { it.stores += listOf(0x15, 0x16) }).also {
        it.connect(this)
        advanceTimeBy(MINUTE)
    }

    @Test fun snoozeGoesToTheWatch() = runTest {
        val rig = alarmRig()
        assertEquals(listOf(true, false, false, false, false), rig.record().snapshot.alarms.map { it.snooze })
        assertTrue(rig.runner.setAlarm(0) { it.copy(snooze = false) })
        assertEquals("15 40 00 05 1E", rig.writesOf("15").last())
    }

    @Test fun alarmsKnowWhenTheyWereLastSeen() = runTest {
        val rig = alarmRig()
        assertEquals(clock.millis(), rig.record().snapshot.alarmsAtMs)
        clock.now = clock.now.plusSeconds(600)
        rig.runner.refresh() // sets the time only
        assertEquals(clock.millis() - 600_000, rig.record().snapshot.alarmsAtMs)
        openSettings(rig)
        rig.io.write(hex("15 40 00 05 1E"))
        leaveSettings(rig)
        assertEquals("changed there", clock.millis(), rig.record().snapshot.alarmsAtMs)
        clock.now = clock.now.plusSeconds(600)
        rig.runner.setAlarm(0) { it.copy(snooze = true) }
        assertEquals("changed here", clock.millis(), rig.record().snapshot.alarmsAtMs)
    }

    @Test fun alarmsChangedOnTheWatchAreTakenOver() = runTest {
        val rig = alarmRig()
        openSettings(rig)
        rig.io.write(hex("15 40 00 06 00"))
        leaveSettings(rig)
        assertEquals(AlarmDto(true, false, 6, 0, snooze = false), rig.record().snapshot.alarms[0])
        assertEquals(1, rig.links.size)
    }

    @Test fun alarmChangedWhileTheWatchsSettingsAreOpenGoesOutAfterwards() = runTest {
        val rig = alarmRig()
        openSettings(rig, 0x15, 0x16)
        assertFalse(rig.runner.setAlarm(0) { it.copy(hour = 9) })
        advanceTimeBy(MINUTE)
        assertEquals(9, rig.record().pending.alarms!![0].hour)
        leaveSettings(rig, 0x15, 0x16)
        assertTrue(rig.record().pending.isEmpty)
        assertEquals("15 50 00 09 1E", rig.writesOf("15").last())
        assertEquals("the connection is left alone", 1, rig.links.size)
    }

    @Test fun alarmGoesOutEvenIfWeMissThatTheSettingsWereClosed() = runTest {
        val rig = alarmRig()
        openSettings(rig, 0x15, 0x16)
        rig.runner.setAlarm(0) { it.copy(hour = 9) }
        rig.io.stores += listOf(0x15, 0x16)
        advanceTimeBy(24 * hour)
        rig.links.last().say("3D 01 02 02 01 00 03 00 2F 28 00 28 00 28 00 FA 00")
        advanceTimeBy(10 * MINUTE)
        assertTrue(rig.record().pending.isEmpty)
    }

    @Test fun alarmChangedOnTheWatchSurvivesAnEditOfAnotherOne() = runTest {
        val rig = freshRig(fullIo().also { it.stores += listOf(0x15, 0x16) })
        rig.store.updateSnapshot(GBX) { it.copy(alarms = List(5) { AlarmDto(false, false, 0, 0, snooze = false) }) }
        rig.runner.setAlarm(0) { it.copy(enabled = true, hour = 9) }
        rig.runner.setAlarm(3) { it.copy(enabled = true, hour = 10) }
        assertEquals(setOf(0, 3), rig.record().pending.alarmsChanged)
        rig.io.write(hex("16 50 00 06 0F 00 00 00 00 00 00 00 00 60 00 01 02")) // by hand, and a fifth
        rig.connect(this)
        assertEquals("16 50 00 06 0F 00 00 00 00 40 00 0A 00 60 00 01 02", rig.writesOf("16").last())
        val now = rig.record()
        assertEquals(listOf(9, 6, 0, 10, 1), now.snapshot.alarms.map { it.hour })
        assertTrue(now.pending.isEmpty)
    }

    /** As stored by the version before this one. */
    @Test fun snoozeOfAWaitingAlarmIsLearntFromTheWatch() = runTest {
        val rig = freshRig(fullIo().also { it.stores += listOf(0x15, 0x16) })
        rig.store.updatePending(GBX) { it.copy(alarms = listOf(AlarmDto(true, false, 7, 0)) + List(4) { AlarmDto(false, false, 0, 0) }) }
        rig.connect(this)
        assertEquals("15 50 00 07 00", rig.writesOf("15").last())
        assertEquals(true, rig.record().snapshot.alarms[0].snooze)
    }

    /** The watch may keep nothing while it looks for the phone; connecting again would only make it ring again. */
    @Test fun alarmWaitingWhileThePhoneIsLookedForDoesNotReconnect() = runTest {
        val rig = Rig(this, store(GBX_100), GBX_100, io(GBX_100, 11), gates = mapOf(3 to CompletableDeferred())) // no endless loop here
        rig.store.updatePending(GBX) { it.copy(alarms = List(5) { AlarmDto(true, false, 7, 0) }) }
        rig.runner.startLoop()
        advanceTimeBy(20_000)
        assertEquals(1, rig.links.size)
        assertEquals(listOf(true), rig.finds)
        rig.io.stores += listOf(0x15, 0x16)
        rig.links[0].say("0A 00")
        advanceTimeBy(10_000)
        assertEquals("goes out once it is over", null, rig.record().pending.alarms)
        assertEquals(1, rig.links.size)
    }

    @Test fun watchLooksForThePhone() = runTest {
        val rig = connectedGbx()
        rig.links[0].say("0A 02")
        runCurrent()
        assertEquals(listOf(true), rig.finds)
        rig.links[0].say("0A 00")
        runCurrent()
        assertEquals(listOf(true, false), rig.finds)
        assertTrue(rig.connected)
    }

    @Test fun gbxConnectionMadeToFindThePhoneRingsIt() = runTest {
        val rig = Rig(this, store(GBX_100), GBX_100, io(GBX_100, 11))
        rig.runner.startLoop()
        runCurrent()
        assertEquals(listOf(true), rig.finds)
        rig.links[0].say("0A 00")
        runCurrent()
        assertEquals(listOf(true, false), rig.finds)
    }

    @Test fun mtgConnectionMadeToFindThePhoneRingsIt() = runTest {
        val rig = Rig(this, store(MTG_B4000), MTG_B4000, io(MTG_B4000, 2))
        rig.runner.appeared()
        runCurrent()
        assertEquals(listOf(true), rig.finds)
    }

    /** Rings for an MTG-B4000 that made a connection to look for the phone. */
    private suspend fun TestScope.ringingMtg(): Rig = Rig(this, store(MTG_B4000), MTG_B4000, io(MTG_B4000, 2)).also {
        it.runner.appeared()
        runCurrent()
    }

    @Test fun mtgMessageStopsTheRinging() = runTest {
        val rig = ringingMtg()
        advanceTimeBy(1_000)
        assertFalse(rig.links[0].closed)
        rig.links[0].say("0A 00")
        runCurrent()
        assertEquals(listOf(true, false), rig.finds)
        assertTrue(rig.links[0].closed)
    }

    @Test fun mtgEndingTheConnectionStopsTheRinging() = runTest {
        val rig = ringingMtg()
        advanceTimeBy(5_000)
        rig.links[0].drop(byWatch = true)
        runCurrent()
        assertEquals(listOf(true, false), rig.finds)
    }

    /** The owner walks about to find it. */
    @Test fun mtgOutOfRangeGoesOnRinging() = runTest {
        val rig = ringingMtg()
        advanceTimeBy(5_000)
        rig.links[0].drop()
        runCurrent()
        assertEquals(listOf(true), rig.finds)
    }

    /** That soon it is not the owner's doing. */
    @Test fun mtgHangingUpAtOnceGoesOnRinging() = runTest {
        val rig = ringingMtg()
        advanceTimeBy(1_000)
        rig.links[0].drop(byWatch = true)
        advanceTimeBy(MINUTE)
        assertEquals(listOf(true), rig.finds)
    }

    @Test fun mtgConnectionIsNotHeldAfterTheSearch() = runTest {
        val rig = ringingMtg()
        advanceTimeBy(MINUTE)
        assertTrue(rig.links[0].closed)
        assertEquals("the phone stops by itself", listOf(true), rig.finds)
    }

    @Test fun gbxSyncsOnceTheSearchIsOver() = runTest {
        val rig = Rig(this, store(GBX_100), GBX_100, io(GBX_100, 11), steps = stepStore())
        rig.runner.startLoop()
        advanceTimeBy(10_000)
        assertFalse("09" in rig.io.writeClasses)
        assertEquals(0, rig.stepReads)
        rig.links[0].say("0A 00")
        advanceTimeBy(1_000)
        assertTrue("09" in rig.io.writeClasses && "1E" in rig.io.writeClasses)
        assertEquals(1, rig.stepReads)
        assertEquals(clock.millis(), rig.record().snapshot.lastSyncEpochMs)
        assertEquals(1, rig.links.size)
    }

    @Test fun gbxSyncsEvenIfItDoesNotSayThatTheSearchIsOver() = runTest {
        val rig = Rig(this, store(GBX_100), GBX_100, io(GBX_100, 11))
        rig.runner.startLoop()
        advanceTimeBy(MINUTE)
        assertTrue("09" in rig.io.writeClasses)
    }

    /** Fails the setup of [n] connections in a row; the time in between, in minutes. */
    private suspend fun TestScope.setupsFailing(n: Int, lost: Boolean, byWatch: Boolean = false): List<Long> {
        val gates = (0..n).associateWith { CompletableDeferred<Unit>() }
        val rig = Rig(this, store(GBX_100), GBX_100, io(GBX_100, 10), setupGates = gates)
        rig.runner.startLoop()
        return (0 until n).map { i ->
            runCurrent()
            val from = currentTime
            if (lost) rig.links[i].drop(byWatch)
            gates.getValue(i).completeExceptionally(IOException("no answer"))
            while (rig.links.size == i + 1) advanceTimeBy(1_000)
            (currentTime - from) / MINUTE
        }
    }

    @Test fun watchAtTheEdgeOfRangeIsTriedAgainSoon() = runTest {
        assertTrue(setupsFailing(8, lost = true).all { it <= 3 })
    }

    @Test fun watchThatIsThereButFailsIsLeftAloneForLonger() = runTest {
        assertEquals(15, setupsFailing(8, lost = false).last())
    }

    @Test fun watchThatHangsUpOnUsIsLeftAloneForLonger() = runTest {
        assertEquals(15, setupsFailing(8, lost = true, byWatch = true).last())
    }

    /** It may keep nothing before that. */
    @Test fun whatWaitsGoesOutAfterTheSearch() = runTest {
        val watch = FakeWatchIo(timerIo().responses + settingsIo().responses + mapOf(0x10 to io(GBX_100, 11).responses.getValue(0x10)), timerNames())
        watch.stores += listOf(0x13, 0x2A, 0x44)
        val rig = settingsRig(watch)
        rig.store.updatePending(GBX) { it.copy(timers = TimerSet(listOf(WatchTimer("RUN", 60))), settings = mapOf(Setting.HOUR_24 to 1)) }
        rig.runner.startLoop()
        advanceTimeBy(10_000)
        assertEquals(emptyList<String>(), rig.io.writes)
        advanceTimeBy(MINUTE) // no word that it is over
        assertTrue(rig.record().pending.isEmpty)
        assertEquals(1, rig.links.size)
    }

    @Test fun changeDuringASearchWaitsWithoutReconnecting() = runTest {
        val rig = connectedGbx() // does not keep alarms
        rig.links[0].say("0A 02")
        runCurrent()
        rig.runner.setAlarm(0) { it.copy(enabled = false) }
        advanceTimeBy(5_000)
        assertEquals(1, rig.links.size)
        assertEquals(setOf(0), rig.record().pending.alarmsChanged)
        rig.io.stores += listOf(0x15, 0x16)
        rig.links[0].say("0A 00")
        advanceTimeBy(5_000)
        assertTrue(rig.record().pending.isEmpty)
        assertEquals(1, rig.links.size)
    }

    /** The watch gets the world city's daylight saving from us. */
    @Test fun clockChangeInTheWorldCitySendsTheZones() = runTest {
        clock.now = Instant.parse("2027-03-27T12:00:00Z")
        val rig = Rig(this, store(GBX_100), GBX_100, io(GBX_100, 10)).also { it.connect(this) }
        val london = testTables.wt.first { testTables.zoneFor(it) == ZoneId.of("Europe/London") }.cityNo
        rig.store.updateSnapshot(GBX) { it.copy(wtCity = london) }
        rig.runner.refresh()
        rig.io.writes.clear()
        rig.runner.refresh()
        assertEquals(listOf("09"), rig.io.writeClasses)
        clock.now = Instant.parse("2027-03-28T01:00:01Z")
        rig.runner.refresh()
        assertTrue("1E" in rig.io.writeClasses)
    }

    @Test fun timersWhoseAnswerIsLateAreLookedForAgain() = runTest {
        val rig = timerRig().also { it.connect(this) }
        rig.io.onWrite = { if (it.startsWith("2A")) rig.io.failingReads["2A"] = WatchTimeout() }
        assertTrue(rig.runner.sendTimers(TimerSet(listOf(WatchTimer("RUN", 60)))))
        assertEquals(null, rig.record().pending.timers)
    }

    @Test fun forgettingDoesNotWaitForASilentWatch() = runTest {
        val rig = Rig(this, store(GBX_100), GBX_100, io(GBX_100, 10), steps = stepStore()) { FakeBulk() }
        rig.runner.startLoop()
        runCurrent()
        rig.links[0].tidyMs = 30_000
        val from = currentTime
        rig.runner.stop(atOnce = true)
        assertEquals(from, currentTime)
    }

    @Test fun runThatWasLeftOutIsNotLookedThrough() = runTest {
        var looked = 0
        val base = runs()
        val rig = Rig(this, store(GBX_100), GBX_100, io(GBX_100, 10), runs = Runs(base.tracker, base.known, base.save, onRead = { looked++ }, onNew = base.onNew))
        rig.runWatch.memory[0x46A100] = ByteArray(256) // no date
        rig.runner.startLoop()
        advanceTimeBy(MINUTE)
        assertEquals(1, saved.size)
        assertEquals(0, looked)
    }

    @Test fun lookingThroughTheRunsIsReported() = runTest {
        var looked = 0
        val base = runs()
        val rig = Rig(this, store(GBX_100), GBX_100, io(GBX_100, 10), runs = Runs(base.tracker, base.known, base.save, onRead = { looked++ }, onNew = base.onNew))
        rig.runWatch.dropAt = 0x47A000
        rig.runner.startLoop()
        advanceTimeBy(MINUTE)
        assertEquals("it failed", 0, looked)
        rig.runWatch.dropAt = null
        advanceTimeBy(15 * MINUTE)
        assertEquals(1, looked)
    }

    private suspend fun TestScope.twoOfAModel(): WatchStore = store(GBX_100).also {
        it.setDevice(GBX2, "second", 2)
        it.updateSnapshot(GBX2) { WatchSnapshot(lastSyncEpochMs = 1) }
    }

    @Test fun twoOfOneModelSideBySide() = runTest {
        val store = twoOfAModel()
        val first = Rig(this, store, GBX_100, timerIo())
        val second = Rig(this, store, GBX_100, timerIo(), id = GBX2)
        listOf(first, second).forEach {
            it.connect(this)
            it.io.writes.clear()
        }
        second.io.stores += listOf(0x15, 0x16)
        assertTrue(second.runner.setAlarm(0) { it.copy(enabled = false) })
        assertTrue(second.runner.sendTimers(runWalk))
        assertEquals("nothing for the first", emptyList<String>(), first.io.writes)
        assertEquals(null, store.record(GBX)!!.snapshot.timers)
        assertEquals(runWalk.asSent(), store.record(GBX2)!!.snapshot.timers)
        first.links[0].drop()
        runCurrent()
        assertEquals(1, second.links.size)
        assertTrue(second.connected)
    }

    /** Both connected, and everything read. */
    private suspend fun TestScope.twoInReach(): Pair<Rig, Rig> {
        val store = twoOfAModel()
        val both = Rig(this, store, GBX_100, fullIo()) to Rig(this, store, GBX_100, fullIo(), id = GBX2)
        both.toList().forEach { it.connect(this) }
        advanceTimeBy(MINUTE)
        both.toList().forEach { it.io.writes.clear() }
        return both
    }

    @Test fun sharedSettingReachesTheOtherWatchSoon() = runTest {
        val (first, second) = twoInReach()
        first.runner.changeSetting(Setting.HOUR_24) { 1 }
        first.runner.changeSetting(Setting.AUTO_PAUSE) { 1 - it }
        advanceTimeBy(3_000)
        assertEquals(listOf("13 07 00 00 00 00 00 00 00 00 01 02"), second.writesOf("13"))
        assertEquals("that one is its own", emptyList<String>(), second.writesOf("40"))
        assertTrue(second.record().pending.isEmpty)
        assertEquals("once is enough", 1, first.writesOf("13").size)
    }

    @Test fun quickTapsReachTheOtherWatchAsOne() = runTest {
        val (first, second) = twoInReach()
        repeat(5) {
            launch { first.runner.changeSetting(Setting.STEP_GOAL, settleMs = 800) { it + 1000 } }
            advanceTimeBy(300)
        }
        advanceTimeBy(5_000)
        assertEquals(listOf(1, 1), listOf(first, second).map { it.writesOf("43").size })
        assertEquals(15_000, second.record().snapshot.settings[Setting.STEP_GOAL])
    }

    @Test fun sharedSettingChangedByHandReachesTheOtherWatch() = runTest {
        val (first, second) = twoInReach()
        openSettings(first)
        first.links[0].write(hex("13 07 00 00 00 00 00 00 00 00 01 02"))
        leaveSettings(first)
        advanceTimeBy(MINUTE)
        assertEquals(1, second.record().snapshot.settings[Setting.HOUR_24])
        assertEquals("not sent back", 1, first.writesOf("13").size)
    }

    @Test fun sharedSettingWaitsUntilTheOtherLeavesItsOwnSettings() = runTest {
        val (first, second) = twoInReach()
        openSettings(second)
        first.runner.changeSetting(Setting.HOUR_24) { 1 }
        advanceTimeBy(5_000)
        assertEquals("it would keep nothing", emptyList<String>(), second.writesOf("13"))
        leaveSettings(second)
        advanceTimeBy(MINUTE)
        assertEquals(1, second.record().snapshot.settings[Setting.HOUR_24])
        assertTrue(second.record().pending.isEmpty)
    }

    @Test fun sharedSettingWaitsForAWatchThatIsAway() = runTest {
        val (first, second) = twoInReach()
        second.runner.stop(atOnce = true)
        first.runner.changeSetting(Setting.STEP_GOAL) { 8000 }
        advanceTimeBy(MINUTE)
        assertEquals(mapOf(Setting.STEP_GOAL to 8000), second.record().pending.settings)
        second.runner.startLoop()
        advanceTimeBy(MINUTE)
        assertEquals(8000, second.record().snapshot.settings[Setting.STEP_GOAL])
        assertTrue(second.record().pending.isEmpty)
        assertEquals(8000, first.record().snapshot.settings[Setting.STEP_GOAL])
    }

    @Test fun unitsOfTheProfileReachTheOtherWatch() = runTest {
        val (first, second) = twoInReach()
        assertEquals(true, first.runner.changeUnits { it.withFeet(true) })
        advanceTimeBy(3_000)
        val p = second.record().snapshot.profile!!
        assertEquals(listOf(true, 48, false), listOf(p.feet, p.height, p.pounds))
        assertNull(second.record().snapshot.unitsDue)
        assertEquals(1230, first.person()!!.heightMm)
    }

    /** The goal for the month is in the unit that the watch has by then. */
    @Test fun milesGoOutBeforeAGoalInMiles() = runTest {
        val rig = freshRig()
        rig.store.updatePending(GBX) { it.copy(settings = mapOf(Setting.MONTH_DISTANCE to 620, Setting.MILES to 1)) }
        rig.connect(this)
        assertEquals(listOf("2F", "43"), rig.io.writes.map { it.take(2) }.filter { it == "2F" || it == "43" })
    }

    @Test fun oneThatHangsDoesNotHoldUpTheOther() = runTest {
        val store = twoOfAModel()
        val hanging = Rig(this, store, GBX_100, io(GBX_100, 10), gates = mapOf(0 to CompletableDeferred()))
        val second = Rig(this, store, GBX_100, io(GBX_100, 10), id = GBX2)
        hanging.runner.startLoop()
        second.runner.startLoop()
        runCurrent()
        assertFalse(hanging.connected)
        assertTrue(second.connected)
        hanging.runner.stop(atOnce = true)
        store.clearWatch(GBX)
        advanceTimeBy(hour)
        assertTrue(second.connected)
        assertEquals(listOf(GBX2), store.watches.first().map { it.id })
    }

    @Test fun forgottenDuringARead() = runTest {
        val store = twoOfAModel()
        val rig = Rig(this, store, GBX_100, io(GBX_100, 10), id = GBX2)
        rig.runner.startLoop()
        runCurrent()
        store.clearWatch(GBX2)
        rig.runner.stop(atOnce = true)
        store.clearWatch(GBX2)
        rig.runner.appeared()
        rig.runner.bluetoothOn()
        rig.runner.startLoop()
        advanceTimeBy(hour)
        assertEquals("not connected again", 1, rig.links.size)
        assertEquals(null, store.record(GBX2))
        assertEquals(1L, store.record(GBX)!!.snapshot.lastSyncEpochMs)
    }

    // What the owner's MTG-B4000 said on 2026-12-25: Kuala Lumpur at home, Zurich in the world.

    private val ff = " FF".repeat(6)
    private val swappedZones = "00 01 06 06 35 01 45 76$ff"
    private val klZurich = Zones(home = 30277, world = 309)

    private fun mtgIo(reason: Int = 1, zones: String = "00 01 06 06 45 76 35 01$ff") = FakeWatchIo(
        io(MTG_B4000, reason).responses + mapOf(
            0x1D to listOf(hex(zones)), 0x1E to listOf(hex("00 45 76 20 04 00"), hex("01 35 01 04 04 02")),
            0x28 to listOf(hex("12 1E 00 00 2C 01 00 00"), WatchTimeout()), 0x13 to listOf(hex("00 06 00 00 00 00 00 00 00 00 00")),
            0x18 to listOf(hex("00 0B" + " 00".repeat(11))), 0x11 to listOf(hex("0F 0F 0F 06 00 50 00 04 00 01 00 00 1E 05")),
        ),
    ).also { it.stores += listOf(0x1D, 0x13, 0x11, 0x18, 0x15) }

    /** Its button was pressed while the app is open. */
    private suspend fun TestScope.mtgRig(io: FakeWatchIo = mtgIo(), press: Boolean = true): Rig {
        uiVisible.value = true
        val store = store(MTG_B4000).also { it.updateSnapshot(MTG) { s -> s.copy(wtCity = 309, zones = klZurich) } }
        return Rig(this, store, MTG_B4000, io).also { if (press) press(it) }
    }

    private fun TestScope.press(rig: Rig) {
        rig.runner.appeared()
        runCurrent()
    }

    private fun TestScope.leave(rig: Rig) {
        rig.links.last().drop()
        advanceTimeBy(MINUTE)
        rig.io.writes.clear()
    }

    private val Rig.transactions get() = io.writes.filter { it.startsWith("21 00") }

    @Test fun mtgBatteryIsKeptUntilTheNextOne() = runTest {
        val rig = mtgRig()
        assertEquals(18, rig.record().snapshot.battery)
        leave(rig)
        press(rig)
        assertEquals("not read this time", 18, rig.record().snapshot.battery)
        assertTrue(rig.connected)
    }

    @Test fun mainDialChangesAtOnce() = runTest {
        val rig = mtgRig()
        rig.runner.changeZones(ZoneEdits(worldOnMain = true))
        assertEquals(listOf("21 00 02"), rig.transactions)
        assertEquals(klZurich.copy(worldOnMain = true), rig.record().snapshot.zones)
        assertTrue(rig.record().pending.isEmpty)
        assertEquals(309, rig.record().snapshot.wtCity)
        leave(rig)
        press(rig)
        assertEquals("a later sync leaves it", "1D $swappedZones", rig.io.writes.single { it.startsWith("1D") })
        assertEquals(klZurich.copy(worldOnMain = true), rig.record().snapshot.zones)
    }

    @Test fun zonesWaitForThePressOfTheButton() = runTest {
        val rig = mtgRig(press = false)
        rig.runner.changeZones(ZoneEdits(homeSummer = SummerTime.On))
        rig.runner.changeZones(ZoneEdits(worldOnMain = true))
        assertEquals(ZoneEdits(worldOnMain = true, homeSummer = SummerTime.On), rig.record().pending.zones)
        assertEquals("what the watch has is not touched", klZurich, rig.record().snapshot.zones)
        press(rig)
        assertEquals(listOf("21 00 03", "21 00 02"), rig.transactions)
        assertEquals(klZurich.copy(worldOnMain = true, homeSummer = SummerTime.On), rig.record().snapshot.zones)
        assertTrue(rig.record().pending.isEmpty)
    }

    @Test fun zonesDoNotGoOutWithAConnectionTheWatchMadeByItself() = runTest {
        val rig = mtgRig(mtgIo(reason = 3), press = false)
        rig.runner.changeZones(ZoneEdits(worldOnMain = true))
        press(rig)
        assertEquals(emptyList<String>(), rig.transactions)
        assertEquals(ZoneEdits(worldOnMain = true), rig.record().pending.zones)
    }

    @Test fun swapOnTheWatchShowsInTheApp() = runTest {
        val rig = mtgRig(mtgIo(zones = swappedZones))
        assertEquals(klZurich.copy(worldOnMain = true), rig.record().snapshot.zones)
        assertEquals(309, rig.record().snapshot.wtCity)
    }

    /** Back to home, then the city, which begins without summer time by hand, then that, then the swap. */
    @Test fun changesMadeWhileAwayGoOutInTheOrderThatWorks() = runTest {
        val rig = mtgRig(mtgIo(zones = swappedZones), press = false)
        rig.store.updateSnapshot(MTG) { it.copy(zones = klZurich.copy(worldOnMain = true)) }
        rig.runner.changeZones(ZoneEdits(worldOnMain = false, worldSummer = SummerTime.Off))
        rig.runner.setWtCity(281)
        assertEquals("belonged to the city before", null, rig.record().pending.zones.worldSummer)
        rig.runner.changeZones(ZoneEdits(worldSummer = SummerTime.On))
        press(rig)
        assertEquals(listOf("21 00 02", "21 00 01", "21 00 01"), rig.transactions)
        assertEquals(Zones(30277, 281, worldSummer = SummerTime.On), rig.record().snapshot.zones)
        assertEquals(281, rig.record().snapshot.wtCity)
        assertTrue(rig.record().pending.isEmpty)
    }

    @Test fun zonesTheWatchRefusesKeepWaiting() = runTest {
        val rig = mtgRig()
        rig.io.failOnce("1D $swappedZones")
        rig.runner.changeZones(ZoneEdits(worldOnMain = true))
        assertEquals(ZoneEdits(worldOnMain = true), rig.record().pending.zones)
        assertEquals(klZurich, rig.record().snapshot.zones)
        assertTrue(rig.connected)
        leave(rig)
        press(rig)
        assertEquals(klZurich.copy(worldOnMain = true), rig.record().snapshot.zones)
    }

    @Test fun changedBackWhileAwayIsNothingToSend() = runTest {
        val rig = mtgRig(press = false)
        rig.runner.changeZones(ZoneEdits(worldOnMain = true))
        rig.runner.changeZones(ZoneEdits(worldOnMain = false))
        press(rig)
        assertEquals(emptyList<String>(), rig.transactions)
        assertTrue(rig.record().pending.isEmpty)
    }

    @Test fun settingsOfTheMtgStayWithIt() = runTest {
        val rig = mtgRig()
        assertTrue(rig.runner.readSettings(MTG_B4000.settings))
        assertEquals(mapOf(Setting.BUTTON_SOUND to 1, Setting.LIGHT_TIME to 6, Setting.LINK_MINUTES to 5), rig.record().snapshot.settings)
        rig.io.writes.clear()
        rig.runner.changeSetting(Setting.BUTTON_SOUND) { 0 }
        rig.runner.changeSetting(Setting.LINK_MINUTES) { 10 }
        assertEquals(listOf("13 02 06 00 00 00 00 00 00 00 00 00", "11 0F 0F 0F 06 00 50 00 04 00 01 00 00 1E 0A"), rig.io.writes)
        assertTrue(rig.record().pending.isEmpty)
        assertEquals("not for other watches", emptyMap<Setting, Int>(), rig.store.settings.first())
    }

    @Test fun settingsOfTheMtgWaitForThePress() = runTest {
        val rig = mtgRig()
        rig.runner.readSettings(MTG_B4000.settings)
        leave(rig)
        rig.runner.changeSetting(Setting.LIGHT_TIME) { 3 }
        assertEquals(mapOf(Setting.LIGHT_TIME to 3), rig.record().pending.settings)
        press(rig)
        assertTrue("13 00 03 00 00 00 00 00 00 00 00 00" in rig.io.writes)
        assertTrue(rig.record().pending.isEmpty)
    }

    @Test fun aSettingTheWatchDoesNotKnowIsNotChanged() = runTest {
        val rig = mtgRig()
        rig.runner.changeSetting(Setting.HOUR_24) { 1 }
        assertTrue(rig.record().pending.isEmpty)
    }
}
