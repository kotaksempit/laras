package com.kotaksempit.laras.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import com.kotaksempit.laras.sync.RawRun
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.util.Base64
import kotlin.math.abs

private const val WALK_PACE_S = 540
private const val JOIN_WITHIN_S = 60L
private const val PAUSE = "pause"

private val Context.runDataStore: DataStore<Preferences> by preferencesDataStore(name = "runs")

/** Each watch has a folder; the switches are for all. */
fun Context.runStore(id: WatchId): RunStore = RunStore(File(filesDir, id.runFolder), applicationContext.runDataStore)

/** [at] in seconds from the start, pauses included. */
@Serializable
data class Sample(val at: Int, val paceS: Int?, val cadence: Int)

@Serializable
data class Lap(val km: Double, val durationS: Int, val paceS: Int?, val kcal: Int, val cadence: Int)

/** A run from the watch. [start] and [end] in epoch seconds; [start] identifies it. Null = not recorded. */
@Serializable
data class Run(
    val start: Long,
    val end: Long,
    val durationS: Int,
    val km: Double? = null,
    val paceS: Int? = null,
    val kcal: Int? = null,
    val cadence: Int? = null,
    val samples: List<Sample> = emptyList(),
    val laps: List<Lap> = emptyList(),
    /** False if parts were missing or not understood. */
    val complete: Boolean = true,
    val walk: Boolean = true,
    /** Goes up with every change, so Health Connect takes the newer one. [sentVersion] is what it has. */
    val version: Int = 1,
    val sentVersion: Int = 0,
    /** What clocks showed after UTC where it was run, in seconds; null for runs saved before this was kept. */
    val offsetS: Int? = null,
)

/** The watch does not know whether it was a walk. */
fun isWalk(paceS: Int?): Boolean = paceS == null || paceS > WALK_PACE_S

/**
 * Runs and paths of one watch, one file each, kept until the owner deletes them. Next to `<start>.json` lies `<start>.raw`,
 * the watch's blocks as received; `<start>.deleted` stands for a run that must not come back.
 */
class RunStore(private val dir: File, private val prefs: DataStore<Preferences>, private val zone: () -> ZoneId = ZoneId::systemDefault) {
    private val mutex = Mutex()
    private val _runs = MutableStateFlow<List<Run>?>(null)

    /** Newest first; null until [load] is done. */
    val runs: StateFlow<List<Run>?> = _runs

    val recordPath: Flow<Boolean> = prefs.data.map { it[RECORD_PATH] ?: false }
    val health: Flow<Boolean> = prefs.data.map { it[HEALTH] ?: false }

    suspend fun setRecordPath(on: Boolean) {
        prefs.edit { it[RECORD_PATH] = on }
    }

    suspend fun setHealth(on: Boolean) {
        prefs.edit { it[HEALTH] = on }
    }

    suspend fun load() = locked { }

    /** Also true for a deleted run. */
    suspend fun has(start: Instant): Boolean =
        locked { runs -> runs.any { it.start == start.epochSecond } || deleted(start.epochSecond).exists() }

    /** Adds a run, unless it is there already or was deleted. */
    suspend fun save(raw: RawRun) = locked { runs ->
        val h = raw.header
        val start = h.start.epochSecond
        if (runs.any { it.start == start } || deleted(start).exists()) return@locked
        val pace = h.pace?.seconds?.toInt()
        write(
            File(dir, "$start.raw"),
            storeJson.encodeToString(raw.blocks.mapValues { Base64.getEncoder().encodeToString(it.value) }),
        )
        put(
            Run(
                start = start,
                end = h.end.epochSecond,
                durationS = h.duration.seconds.toInt(),
                km = h.distanceKm,
                paceS = pace,
                kcal = h.kcal,
                cadence = h.cadence,
                samples = raw.samples.map { Sample(it.at.seconds.toInt(), it.pace?.seconds?.toInt(), it.cadence) },
                laps = raw.laps.map { Lap(it.km, it.duration.seconds.toInt(), it.pace?.seconds?.toInt(), it.kcal, it.cadence) },
                complete = raw.complete,
                walk = isWalk(pace),
                offsetS = zone().rules.getOffset(h.start).totalSeconds,
            ),
        )
    }

    /** The watch's blocks as received, for parts of them we may understand later. */
    suspend fun blocks(start: Long): Map<String, ByteArray> = locked {
        storeJson.decodeFromString<Map<String, String>>(File(dir, "$start.raw").readText())
            .mapValues { Base64.getDecoder().decode(it.value) }
    }

    suspend fun setWalk(start: Long, walk: Boolean) = locked { runs ->
        runs.find { it.start == start && it.walk != walk }?.let { put(it.copy(walk = walk, version = it.version + 1)) }
    }

    /** Health Connect now has this [version]. */
    suspend fun markSent(start: Long, version: Int) = locked { runs ->
        runs.find { it.start == start }?.let { put(it.copy(sentVersion = version)) }
    }

    /** Removes a run and its path for good. */
    suspend fun delete(start: Long) = locked { runs ->
        write(deleted(start), "")
        pathFile(start)?.delete()
        File(dir, "$start.raw").delete()
        File(dir, "$start.json").delete()
        _runs.value = runs.filter { it.start != start }
    }

    /**
     * Deletes the paths begun [before] that no run belongs to. Only right after all runs of the watch were read: then
     * theirs was deleted there, or never saved. A run can have several, as the watch may begin it again after a lost
     * connection.
     */
    suspend fun dropPathsWithoutRun(before: Long) = locked { runs ->
        val files = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty().mapNotNull { it.name.removeSuffix(".json").toLongOrNull() }
        val taken = runs.map { it.start - JOIN_WITHIN_S..it.end + JOIN_WITHIN_S } + files.map { it - JOIN_WITHIN_S..it + JOIN_WITHIN_S }
        paths().filter { f -> startOf(f)?.let { start -> start < before && taken.none { start in it } } == true }.forEach { it.delete() }
    }

    /** Starts the path of a run beginning at [start], or goes on with it. */
    fun openPath(start: Long): PathWriter {
        dir.mkdirs()
        return PathWriter(File(dir, "$PATH$start$PATH_END"))
    }

    /** The path recorded during [run], if any, without its pauses. */
    suspend fun path(run: Run): Path? = locked { pathFile(run.start)?.let { read(it).whileRecorded(run) } }

    /** Everything the phone recorded from [start]. */
    suspend fun pathAt(start: Long): Path? = locked { File(dir, "$PATH$start$PATH_END").takeIf { it.exists() }?.let { read(it) } }

    private fun deleted(start: Long) = File(dir, "$start.deleted")

    private fun startOf(path: File): Long? = path.name.removePrefix(PATH).removeSuffix(PATH_END).toLongOrNull()

    private fun paths(): List<File> = dir.listFiles { f -> f.name.startsWith(PATH) && f.name.endsWith(PATH_END) }.orEmpty().toList()

    private fun pathFile(start: Long): File? =
        paths().mapNotNull { f -> startOf(f)?.let { f to abs(it - start) } }
            .filter { it.second <= JOIN_WITHIN_S }
            .minByOrNull { it.second }?.first

    private fun read(file: File): Path {
        val parts = mutableListOf(mutableListOf<Point>())
        file.forEachLine { line ->
            if (line == PAUSE) {
                parts += mutableListOf<Point>()
            } else {
                runCatching { storeJson.decodeFromString<Point>(line) }.onSuccess { parts.last() += it }
            }
        }
        return Path(startOf(file) ?: 0, parts.filter { it.isNotEmpty() })
    }

    /** Caller holds [mutex]. */
    private fun put(run: Run) {
        write(File(dir, "${run.start}.json"), storeJson.encodeToString(run))
        _runs.value = (_runs.value.orEmpty().filter { it.start != run.start } + run).sortedByDescending { it.start }
    }

    /** All or nothing, so that a crash cannot leave half a file. */
    private fun write(file: File, text: String) {
        val tmp = File(dir, "${file.name}.tmp")
        tmp.outputStream().use {
            it.write(text.toByteArray())
            it.fd.sync()
        }
        if (!tmp.renameTo(file)) throw IOException("cannot save ${file.extension} file")
    }

    private suspend fun <T> locked(block: (List<Run>) -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            dir.mkdirs()
            block(_runs.value ?: readAll().also { _runs.value = it })
        }
    }

    private fun readAll(): List<Run> = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
        .mapNotNull { f -> runCatching { storeJson.decodeFromString<Run>(f.readText()) }.getOrNull() }
        .filter { !deleted(it.start).exists() }
        .sortedByDescending { it.start }

    private companion object {
        const val PATH = "path-"
        const val PATH_END = ".jsonl"
        val RECORD_PATH = booleanPreferencesKey("record_path")
        val HEALTH = booleanPreferencesKey("health")
    }
}

/** Where a path goes while it is recorded. */
interface PathLog {
    fun append(p: Point)
    fun pause()
    fun close()
}

/** Writes a path as it happens; each line is handed to the system at once, so little is lost if the app is killed. */
class PathWriter(file: File) : PathLog {
    private val out = file.appendingWriter()

    override fun append(p: Point) = line(storeJson.encodeToString(p))

    override fun pause() = line(PAUSE)

    override fun close() = out.close()

    private fun line(s: String) {
        out.write(s + "\n")
        out.flush()
    }

    /** Goes on after what is there; a line cut off by a crash is ended first. */
    private fun File.appendingWriter() = run {
        val cutOff = exists() && length() > 0 && readBytes().last() != '\n'.code.toByte()
        appendOutput().also { if (cutOff) it.write("\n") }
    }

    private fun File.appendOutput() = java.io.FileOutputStream(this, true).writer()
}
