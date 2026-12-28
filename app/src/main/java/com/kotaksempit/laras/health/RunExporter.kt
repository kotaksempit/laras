package com.kotaksempit.laras.health

import com.kotaksempit.laras.data.Path
import com.kotaksempit.laras.data.Point
import com.kotaksempit.laras.data.Run
import com.kotaksempit.laras.data.RunStore
import com.kotaksempit.laras.data.WatchId
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock

private const val HISTORY_S = 30 * 86_400L

/**
 * Raise this when runs are sent differently, so that those already sent are replaced. 1: pauses no longer marked.
 * 2: without what the phone measured during pauses.
 */
private const val FORM = 2

/** Grows with every change to the run, and with every change to how runs are sent. */
fun sentAs(run: Run): Int = FORM * 1000 + run.version

/** Where runs go. */
interface RunSink {
    /** Whether the user lets us write runs. The path is optional. */
    suspend fun allowed(): Boolean

    /** Adds a run, or replaces one written before in an older version. */
    suspend fun write(id: WatchId, run: Run, path: Path?)
}

/** Copies the saved runs of all watches to [sink] while the user has that turned on. */
class RunExporter(
    private val stores: suspend () -> Map<WatchId, RunStore>,
    private val sink: RunSink,
    private val clock: Clock,
    private val note: (String) -> Unit,
) {
    private val mutex = Mutex()

    /** Sends the runs of the last 30 days that were not sent, or have changed since. Otherwise as [StepExporter.push]. */
    suspend fun push() = mutex.withLock {
        try {
            val stores = stores()
            val switch = stores.values.firstOrNull() ?: return@withLock
            if (!switch.health.first()) return@withLock
            if (!sink.allowed()) {
                switch.setHealth(false)
                note("health: permission for runs withdrawn, turned off")
                return@withLock
            }
            stores.forEach { (id, store) -> push(id, store) }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            note("health: runs not sent, ${e.javaClass.simpleName}")
        }
    }

    private suspend fun push(id: WatchId, store: RunStore) {
        store.load()
        val since = clock.instant().epochSecond - HISTORY_S
        val due = store.runs.value.orEmpty().filter { it.start >= since && sentAs(it) > it.sentVersion }.sortedBy { it.start }
        var sent = 0
        for (run in due) {
            try { // one that is refused must not hold up the others
                sink.write(id, run, store.path(run))
                store.markSent(run.start, sentAs(run))
                sent++
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                note("health: a run was not sent, ${e.javaClass.simpleName}")
            }
        }
        if (sent > 0) note("health: $sent runs sent")
    }
}

/** The path as Health Connect takes it: exact enough, within the run, and always going forward in time. */
fun routePoints(run: Run, path: Path): List<Point> {
    val out = mutableListOf<Point>()
    for (p in path.parts.flatten()) {
        if (p.usable && p.t in run.start * 1000 until run.end * 1000 && p.t > (out.lastOrNull()?.t ?: 0)) out += p
    }
    return out
}
