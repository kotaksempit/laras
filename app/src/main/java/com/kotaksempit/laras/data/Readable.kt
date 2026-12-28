package com.kotaksempit.laras.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.retryWhen
import java.io.IOException

private const val AGAIN_MS = 10_000L

/** Gives [other] while the storage behind this cannot be read, and tries again. */
fun <T> Flow<T>.orWhileUnreadable(other: T): Flow<T> = retryWhen { e, _ ->
    (e is IOException).also {
        if (it) {
            emit(other)
            delay(AGAIN_MS)
        }
    }
}
