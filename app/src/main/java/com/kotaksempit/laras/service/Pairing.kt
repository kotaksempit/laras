package com.kotaksempit.laras.service

import com.kotaksempit.laras.data.WatchId
import com.kotaksempit.laras.data.WatchRecord
import com.kotaksempit.laras.data.WatchStore
import com.kotaksempit.laras.protocol.WatchModel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What Android keeps about our watches: registrations, by number and address, and Bluetooth pairings. */
interface PairingSystem {
    fun associations(address: String): List<Int>
    fun disassociate(association: Int)

    /** Before Android 16 only the owner can do this. */
    fun removeBond(association: Int)

    /** Returns once Android has no Bluetooth pairing with [address], or if that does not happen. */
    suspend fun awaitNoBond(address: String)

    /** Asks to be told when the watch is near. */
    fun observe(association: Int, address: String)
}

sealed interface Paired {
    data class Added(val id: WatchId) : Paired

    /** It was one of ours all along. */
    data class Already(val name: String) : Paired

    /** Not known, and it did not say what it is. */
    data object NoModel : Paired
}

/** Adds and forgets watches. [end] stops everything about one and clears its record, [begin] connects. */
class Pairing(
    private val store: WatchStore,
    private val system: PairingSystem,
    private val end: suspend (WatchId) -> Unit,
    private val begin: suspend (WatchId) -> Unit,
) {
    /** One at a time, as they remove each other's registrations. */
    private val mutex = Mutex()

    /** Android has registered the watch at [address] as [association]. [model] is what its name says, if it could be read. */
    suspend fun paired(association: Int, address: String, model: WatchModel?): Paired = mutex.withLock {
        val known = store.at(address)
        val record = known?.let { store.record(it) }
        if (record != null && !record.snapshot.needsRepair) return@withLock leaveAlone(record, association)
        val kind = known?.model ?: model
        if (kind == null) {
            system.disassociate(association)
            return@withLock Paired.NoModel
        }
        val place = record?.let { store.placeOf(it.id) }
        if (record != null) {
            end(record.id)
            system.removeBond(association)
            system.awaitNoBond(address) // or it would end the new connection
        }
        (system.associations(address) - association).forEach(system::disassociate)
        val id = store.enter(kind, address, place)
        store.askAbout(id)
        store.setDevice(id, address, association)
        store.giveSettings(id)
        store.select(id)
        system.observe(association, address)
        begin(id)
        Paired.Added(id)
    }

    /** A watch that is paired may have been picked by mistake, so it is only connected and shown. */
    private suspend fun leaveAlone(record: WatchRecord, association: Int): Paired {
        val before = record.associationId
        val kept = if (before != null && before in system.associations(record.address)) before else association
        if (kept != association) system.disassociate(association)
        if (kept != before) store.setDevice(record.id, record.address, kept)
        system.observe(kept, record.address) // before Android 16 this goes by address, and may have ended with the other
        store.select(record.id)
        begin(record.id)
        return Paired.Already(record.name)
    }

    suspend fun forget(id: WatchId): Unit = mutex.withLock {
        val association = store.record(id)?.associationId
        end(id)
        if (association != null) {
            system.removeBond(association)
            system.disassociate(association)
        }
    }
}
