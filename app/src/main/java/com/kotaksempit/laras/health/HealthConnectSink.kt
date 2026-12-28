package com.kotaksempit.laras.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import java.time.Instant
import java.time.ZoneId

/** What steps ask for. */
val WRITE_STEPS: String = HealthPermission.getWritePermission(StepsRecord::class)

enum class HealthStatus { Ready, NeedsUpdate, Missing }

fun healthStatus(context: Context): HealthStatus = when (HealthConnectClient.getSdkStatus(context)) {
    HealthConnectClient.SDK_AVAILABLE -> HealthStatus.Ready
    HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HealthStatus.NeedsUpdate
    else -> HealthStatus.Missing
}

/** Writes the GBX-100's hours to the phone's Health Connect. */
class HealthConnectSink(private val context: Context) : HealthSink {
    private val client get() = HealthConnectClient.getOrCreate(context)

    override suspend fun allowed(): Boolean = WRITE_STEPS in client.permissionController.getGrantedPermissions()

    override suspend fun write(hours: Map<Long, Int>) {
        val zone = ZoneId.systemDefault().rules
        client.insertRecords(
            hours.map { (hour, n) ->
                val start = Instant.ofEpochSecond(hour * 3600)
                val end = start.plusSeconds(3600)
                StepsRecord(
                    startTime = start,
                    startZoneOffset = zone.getOffset(start),
                    endTime = end,
                    endZoneOffset = zone.getOffset(end),
                    count = n.toLong(),
                    // The fixed id makes a repeat replace the record; the larger count wins as the newer version.
                    metadata = Metadata.autoRecorded(
                        device = Device(type = Device.TYPE_WATCH, manufacturer = "Casio", model = "GBX-100"),
                        clientRecordId = "steps-$hour",
                        clientRecordVersion = n.toLong(),
                    ),
                )
            },
        )
    }
}
