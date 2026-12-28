package com.kotaksempit.laras.sync

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** One connection to a watch. Used once: after [close] or a drop, make a new one. */
interface WatchLink : WatchIo {
    val isConnected: StateFlow<Boolean>

    /** The watch ended the connection itself; false while it is up, and when it was lost. */
    val endedByWatch: Boolean

    /** What the watch says by itself about runs, its condition and its readiness, each message once. */
    val events: Flow<ByteArray>

    /** Connects and gets the link ready for requests. With [autoConnect], waits until the watch is in range. */
    suspend fun connect(autoConnect: Boolean)

    /** Bonds with the watch if needed; the system may ask the user. False if it did not happen. */
    suspend fun ensureBonded(): Boolean

    /** Runs [block] with bulk-transfer notifications on, and turns them off afterwards. Without [replies], only those for data. */
    suspend fun <T> bulk(replies: Boolean = true, block: suspend BulkIo.() -> T): T

    /** One piece of a message for the watch to show, as it goes out. Not answered. */
    suspend fun message(piece: ByteArray)

    fun close()
}
