package com.kotaksempit.laras.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import com.kotaksempit.laras.data.Path
import com.kotaksempit.laras.data.Run
import com.kotaksempit.laras.data.WatchId
import com.kotaksempit.laras.data.shownDistance
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.zone.ZoneRules

private val NEEDED = setOf(
    HealthPermission.getWritePermission(ExerciseSessionRecord::class),
    HealthPermission.getWritePermission(DistanceRecord::class),
    HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class),
)

/** What runs ask for. Without the last one they are sent without their path. */
val WRITE_RUNS: Set<String> = NEEDED + HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE

fun mayWriteRuns(granted: Set<String>): Boolean = granted.containsAll(NEEDED)

/** Writes runs to the phone's Health Connect. */
class HealthConnectRuns(private val context: Context) : RunSink {
    private val client get() = HealthConnectClient.getOrCreate(context)

    private suspend fun granted() = client.permissionController.getGrantedPermissions()

    override suspend fun allowed(): Boolean = mayWriteRuns(granted())

    override suspend fun write(id: WatchId, run: Run, path: Path?) {
        val withRoute = HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE in granted()
        client.insertRecords(runRecords(id, run, path, withRoute, ZoneId.systemDefault().rules))
    }
}

/** A run as Health Connect takes it: one session, and its distance and calories if known. [zone] is for runs that do not know theirs. */
fun runRecords(id: WatchId, run: Run, path: Path?, withRoute: Boolean, zone: ZoneRules): List<Record> {
    // The first watch of a model goes on with the ids from when there was only one.
    val name = if (id.n == 1) "run-${run.start}" else "run-${id.key}-${run.start}"
    val start = Instant.ofEpochSecond(run.start)
    val end = Instant.ofEpochSecond(maxOf(run.end, run.start + 1))
    val startsAt = run.offsetS?.let(ZoneOffset::ofTotalSeconds) ?: zone.getOffset(start)
    val endsAt = if (run.offsetS != null) startsAt else zone.getOffset(end)
    fun metadata(record: String) = Metadata.autoRecorded(
        device = Device(type = Device.TYPE_WATCH, manufacturer = "Casio", model = id.model.displayName),
        clientRecordId = record,
        clientRecordVersion = sentAs(run).toLong(),
    )
    val route = path?.takeIf { withRoute }
        ?.let { routePoints(run, it) }.orEmpty()
        .map { p ->
            ExerciseRoute.Location(
                time = Instant.ofEpochMilli(p.t), latitude = p.lat, longitude = p.lon,
                horizontalAccuracy = Length.meters(p.acc.toDouble()), altitude = p.alt?.let(Length::meters),
            )
        }
    val records = mutableListOf<Record>(
        ExerciseSessionRecord(
            startTime = start,
            startZoneOffset = startsAt,
            endTime = end,
            endZoneOffset = endsAt,
            metadata = metadata(name),
            exerciseType = if (run.walk) ExerciseSessionRecord.EXERCISE_TYPE_WALKING else ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            // No segments for pauses: Samsung Health shows each one as a workout of its own.
            exerciseRoute = route.takeIf { it.isNotEmpty() }?.let(::ExerciseRoute),
        ),
    )
    shownDistance(run, path)?.let {
        records += DistanceRecord(
            startTime = start, startZoneOffset = startsAt, endTime = end, endZoneOffset = endsAt,
            distance = Length.kilometers(it.km), metadata = metadata("$name-km"),
        )
    }
    run.kcal?.let {
        records += TotalCaloriesBurnedRecord(
            startTime = start, startZoneOffset = startsAt, endTime = end, endZoneOffset = endsAt,
            energy = Energy.kilocalories(it.toDouble()), metadata = metadata("$name-kcal"),
        )
    }
    return records
}
