package com.kotaksempit.laras.sync

/** Request/response access to the watch's all-features characteristic (protocol §1.6). */
interface WatchIo {
    /** Sends a read request for [cls] and returns the response payload without the class byte. */
    suspend fun read(cls: Int, vararg args: Int): ByteArray

    /** Writes [value] (class byte included) and waits for the write to complete. */
    suspend fun write(value: ByteArray)

    /** Like [write], then waits up to [withinMs] for what the watch says about it. Returns that without the class byte. */
    suspend fun ask(value: ByteArray, withinMs: Long): ByteArray
}

/** The watch answered with an `FF` error notification. */
class WatchError(val status: Int) : Exception("watch error status $status")

/** No response within the request timeout. */
class WatchTimeout : Exception("watch did not respond")
