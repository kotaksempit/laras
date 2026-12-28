package com.kotaksempit.laras.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class ReadableTest {
    @Test fun unreadableStorageIsReadAgain() = runTest {
        var tries = 0
        val stored = flow {
            if (tries++ < 2) throw IOException("busy")
            emit(7)
        }
        assertEquals(listOf(0, 0, 7), stored.orWhileUnreadable(0).toList())
        assertEquals(20_000, currentTime)
    }

    @Test fun otherErrorsAreNotHidden() {
        assertThrows(IllegalStateException::class.java) {
            runTest { flow<Int> { throw IllegalStateException() }.orWhileUnreadable(0).take(1).toList() }
        }
    }
}
