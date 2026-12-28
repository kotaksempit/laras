package com.kotaksempit.laras.health

import com.kotaksempit.laras.data.StepStore
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock

private const val HISTORY_HOURS = 30 * 24

/** Where completed hours go. Hours are UTC epoch hours. */
interface HealthSink {
    /** Whether the user lets us write steps. */
    suspend fun allowed(): Boolean

    /** Adds hours, or replaces ones written before with a smaller count. */
    suspend fun write(hours: Map<Long, Int>)
}

/**
 * Copies the saved steps of all watches to [sink] while the user has that turned on: for each hour the highest count, so
 * that watches worn together do not count twice.
 */
class StepExporter(
    private val stores: suspend () -> List<StepStore>,
    private val sink: HealthSink,
    private val clock: Clock,
    private val note: (String) -> Unit,
) {
    private val mutex = Mutex()

    /**
     * Sends the completed hours of the last 30 days that were not sent, or have grown since. Turns itself off
     * if the permission is gone. After any other failure the hours stay unsent, for next time.
     */
    suspend fun push() = mutex.withLock {
        try {
            val stores = stores()
            val data = stores.map { it.data.first() }
            if (data.none { it.health }) return@withLock
            if (!sink.allowed()) {
                stores.first().setHealth(false)
                note("health: permission withdrawn, turned off")
                return@withLock
            }
            val current = clock.instant().epochSecond / 3600
            val due = mutableMapOf<Long, Int>()
            data.flatMap { it.hours.keys }.filterTo(sortedSetOf()) { it in current - HISTORY_HOURS until current }.forEach { hour ->
                val most = data.maxOf { it.hours[hour] ?: 0 }
                if (most > data.maxOf { it.sent[hour] ?: 0 }) due[hour] = most
            }
            if (due.isEmpty()) return@withLock
            sink.write(due)
            // With the watch that counted most, as that one still has the hour: days can be deleted from each.
            stores.forEachIndexed { i, store -> store.markSent(due.filter { (hour, n) -> data[i].hours[hour] == n }) }
            note("health: ${due.size} hours sent")
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            note("health: not sent, ${e.javaClass.simpleName}")
        }
    }
}
