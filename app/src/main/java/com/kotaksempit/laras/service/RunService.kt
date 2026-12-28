package com.kotaksempit.laras.service

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.HandlerThread
import android.os.IBinder
import com.kotaksempit.laras.R
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.ble.PacketLog
import com.kotaksempit.laras.data.Point
import com.kotaksempit.laras.sync.Positions
import kotlinx.coroutines.CompletableDeferred

/** Whether Android lets us follow the phone while the app is closed, and exactly enough to be of use. */
fun mayFollowPhone(context: Context): Boolean =
    listOf(ACCESS_FINE_LOCATION, ACCESS_BACKGROUND_LOCATION).all { context.checkSelfPermission(it) == PERMISSION_GRANTED }

/** Positions from the phone's GPS, by way of [RunService]. */
class PhonePositions(private val context: Context) : Positions {
    override suspend fun start(onPoint: (Point) -> Unit): Boolean {
        val gps = context.getSystemService(LocationManager::class.java)?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true
        if (!gps || !mayFollowPhone(context)) return false
        val started = CompletableDeferred<Boolean>()
        RunService.wanted = RunService.Wanted(onPoint, started)
        // untested on the watch's signal alone: whether Android allows this with the app closed (design §12.7)
        context.startForegroundService(Intent(context, RunService::class.java))
        return started.await()
    }

    override fun stop() {
        RunService.wanted = null
        // One still starting ends itself: Android ends the app if a service is stopped before it shows its notification.
        RunService.running?.end()
    }
}

/** Follows the phone during a run, with a silent notification. Knows nothing about runs itself. */
class RunService : Service() {
    class Wanted(val onPoint: (Point) -> Unit, val started: CompletableDeferred<Boolean>)

    private val thread = HandlerThread("positions")
    private val listener = LocationListener { l -> wanted?.onPoint?.invoke(l.toPoint()) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Watch.init(applicationContext)
        thread.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            Watch.stopFollowing()
            // Normally that ends us; if no run is known, nothing else will.
            if (wanted == null) end()
            return START_NOT_STICKY
        }
        val w = wanted
        val ok = try {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            if (w != null) follow()
            w != null
        } catch (e: Exception) {
            PacketLog.note("run: location refused, ${e.javaClass.simpleName}")
            // Android insists on a notification once a service was asked for, even to end it.
            runCatching { startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) }
            false
        }
        running = this
        val stay = ok && wanted === w // it may have been called off in the meantime
        if (!stay) end()
        w?.started?.complete(stay)
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission") // checked before the service is started; refusals are caught
    private fun follow() {
        getSystemService(LocationManager::class.java)
            .requestLocationUpdates(LocationManager.GPS_PROVIDER, EVERY_MS, 0f, listener, thread.looper)
    }

    fun end() {
        running = null
        getSystemService(LocationManager::class.java).removeUpdates(listener)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        getSystemService(LocationManager::class.java).removeUpdates(listener)
        thread.quitSafely()
        if (running === this) running = null
        super.onDestroy()
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "recording a run", NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                setShowBadge(false)
            },
        )
        val stop = PendingIntent.getService(
            this, 0, Intent(this, RunService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_sync)
            .setContentTitle("recording run")
            .setContentText("following your path until the run ends")
            .addAction(Notification.Action.Builder(null, "stop", stop).build())
            .setOngoing(true)
            .build()
    }

    private fun Location.toPoint() = Point(
        t = time,
        lat = latitude,
        lon = longitude,
        acc = if (hasAccuracy()) accuracy else Float.MAX_VALUE,
        alt = if (hasAltitude()) altitude else null,
        speed = if (hasSpeed()) speed else null,
    )

    companion object {
        private const val CHANNEL = "run"
        private const val NOTIFICATION_ID = 2
        private const val STOP = "stop"
        private const val EVERY_MS = 1_000L

        /** Who wants positions; null once nobody does. */
        @Volatile var wanted: Wanted? = null
        @Volatile var running: RunService? = null
    }
}
