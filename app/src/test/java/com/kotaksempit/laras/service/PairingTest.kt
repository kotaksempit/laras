package com.kotaksempit.laras.service

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.kotaksempit.laras.GBX
import com.kotaksempit.laras.GBX2
import com.kotaksempit.laras.data.WatchId
import com.kotaksempit.laras.data.WatchSnapshot
import com.kotaksempit.laras.data.WatchStore
import com.kotaksempit.laras.protocol.BodyUnits
import com.kotaksempit.laras.protocol.Setting
import com.kotaksempit.laras.protocol.WatchModel.GBX_100
import com.kotaksempit.laras.protocol.WatchModel.MTG_B4000
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class PairingTest {
    @get:Rule val tmp = TemporaryFolder()

    /** What happened, in order. */
    private val done = mutableListOf<String>()
    private val registered = mutableMapOf<Int, String>()
    private val system = object : PairingSystem {
        override fun associations(address: String) = registered.filterValues { it.equals(address, ignoreCase = true) }.keys.toList()
        override fun disassociate(association: Int) {
            registered -= association
            done += "disassociate $association"
        }
        override fun removeBond(association: Int) { done += "remove bond" }
        override suspend fun awaitNoBond(address: String) {
            done += "wait"
            waiting?.await()
        }
        override fun observe(association: Int, address: String) { done += "observe $association" }
    }
    private var waiting: CompletableDeferred<Unit>? = null
    private lateinit var store: WatchStore
    private lateinit var pairing: Pairing

    private fun TestScope.setUp() {
        store = WatchStore(PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "watch.preferences_pb") })
        pairing = Pairing(
            store, system,
            end = {
                store.clearWatch(it)
                done += "end ${it.key}"
            },
            begin = { done += "begin ${it.key}" },
        )
    }

    private suspend fun pair(association: Int, address: String, model: com.kotaksempit.laras.protocol.WatchModel? = GBX_100): Paired {
        registered[association] = address
        done.clear()
        return pairing.paired(association, address, model)
    }

    @Test fun newWatch() = runTest {
        setUp()
        store.updateSettings()
        assertEquals(Paired.Added(GBX), pair(1, "AA"))
        assertEquals(Paired.Added(GBX2), pair(2, "BB"))
        assertEquals(listOf("observe 2", "begin GBX_100-2"), done.takeLast(2))
        assertEquals("the first is left alone", emptyList<String>(), done.filter { it.endsWith("GBX_100") || it == "disassociate 1" })
        assertEquals(GBX2, store.selected.first())
        assertEquals(2, store.record(GBX2)!!.associationId)
        assertEquals("what was chosen goes along", mapOf(Setting.HOUR_24 to 1), store.record(GBX2)!!.pending.settings)
    }

    private suspend fun WatchStore.updateSettings() = takeSettings(GBX, mapOf(Setting.HOUR_24 to 1)).also { clearWatch(GBX) }

    /** It may have been picked by mistake. */
    @Test fun pairedOneIsLeftAlone() = runTest {
        setUp()
        pair(1, "AA")
        store.updateSnapshot(GBX) { WatchSnapshot(lastSyncEpochMs = 5, wtCity = 281) }
        store.updatePending(GBX) { it.copy(wtCity = 160) }
        store.rename(GBX, "black")
        pair(2, "BB")
        val before = store.record(GBX)
        assertEquals(Paired.Already("black"), pair(3, "aa", null))
        assertEquals(before, store.record(GBX))
        assertEquals(mapOf(1 to "AA", 2 to "BB"), registered)
        assertEquals(listOf("disassociate 3", "observe 1", "begin GBX_100"), done)
        assertEquals(GBX, store.selected.first())
    }

    @Test fun pairedOneWhoseRegistrationAndroidReplaced() = runTest {
        setUp()
        pair(1, "AA")
        registered.clear()
        assertEquals(Paired.Already("GBX-100"), pair(2, "AA"))
        assertEquals(2, store.record(GBX)!!.associationId)
        assertEquals(mapOf(2 to "AA"), registered)
        assertEquals(listOf("observe 2", "begin GBX_100"), done)
        assertEquals("the same one again", Paired.Already("GBX-100"), pair(2, "AA"))
        assertEquals(mapOf(2 to "AA"), registered)
    }

    /** The removal must be over before the new connection, or it ends that. */
    @Test fun pairAgainInOrder() = runTest {
        setUp()
        pair(1, "AA")
        store.rename(GBX, "black")
        store.updateSnapshot(GBX) { it.copy(needsRepair = true) }
        assertEquals(Paired.Added(GBX), pair(2, "AA"))
        assertEquals(listOf("end GBX_100", "remove bond", "wait", "disassociate 1", "observe 2", "begin GBX_100"), done)
        assertEquals(false, store.record(GBX)!!.snapshot.needsRepair)
        assertEquals("black", store.record(GBX)!!.name)
    }

    @Test fun forgottenOneComesBack() = runTest {
        setUp()
        pair(1, "AA")
        pair(2, "BB")
        store.rename(GBX2, "white")
        pairing.forget(GBX2)
        assertNull(store.record(GBX2))
        assertEquals(mapOf(1 to "AA"), registered)
        assertEquals(Paired.Added(GBX2), pair(3, "BB", null))
        assertEquals("white", store.record(GBX2)!!.name)
    }

    @Test fun unknownNameAddsNothing() = runTest {
        setUp()
        assertEquals(Paired.NoModel, pair(1, "AA", null))
        assertEquals(emptyMap<Int, String>(), registered)
        assertEquals(emptyList<Any>(), store.watches.first())
        assertNull(store.at("AA"))
    }

    @Test fun forgetEndsOnlyThatOne() = runTest {
        setUp()
        pair(1, "AA")
        pair(2, "BB", MTG_B4000)
        val other = store.record(WatchId(MTG_B4000))
        done.clear()
        pairing.forget(GBX)
        assertEquals(listOf("end GBX_100", "remove bond", "disassociate 1"), done)
        assertEquals(other, store.record(WatchId(MTG_B4000)))
    }

    @Test fun pairAgainKeepsItsPlace() = runTest {
        setUp()
        pair(1, "AA")
        pair(2, "BB")
        store.updateSnapshot(GBX) { it.copy(needsRepair = true) }
        pair(3, "AA")
        assertEquals(listOf(GBX, GBX2), store.watches.first().map { it.id })
        pairing.forget(GBX)
        pair(4, "AA")
        assertEquals("forgotten in between", listOf(GBX2, GBX), store.watches.first().map { it.id })
    }

    /** Otherwise each would remove the registration of the other. */
    @Test fun oneAfterTheOther() = runTest {
        setUp()
        pair(1, "AA")
        store.updateSnapshot(GBX) { it.copy(needsRepair = true) }
        registered[2] = "AA"
        registered[3] = "AA"
        waiting = CompletableDeferred()
        val first = async { pairing.paired(2, "AA", GBX_100) }
        runCurrent()
        val second = async { pairing.paired(3, "AA", GBX_100) }
        runCurrent()
        waiting!!.complete(Unit)
        assertEquals(Paired.Added(GBX), first.await())
        assertEquals(Paired.Already("GBX-100"), second.await())
        assertEquals("the one on record is there", setOf(store.record(GBX)!!.associationId), registered.keys)
    }

    @Test fun ownerIsAskedAboutTheFirstWatchThatUsesIt() = runTest {
        setUp()
        pair(1, "AA", com.kotaksempit.laras.protocol.WatchModel.MTG_B4000)
        assertEquals(null, store.aboutDue.first())
        pair(2, "BB")
        assertEquals(GBX, store.aboutDue.first())
    }
}
