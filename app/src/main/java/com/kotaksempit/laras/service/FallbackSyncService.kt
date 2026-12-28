package com.kotaksempit.laras.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.kotaksempit.laras.R
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.ble.PacketLog

/**
 * "Reliable" background mode: keeps the process alive so that [Watch] can hold its connections. Shows a
 * silent minimum-importance notification.
 */
class FallbackSyncService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Watch.init(applicationContext)
        try {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: SecurityException) { // started again by the system after the permission was taken away
            PacketLog.note("fallback not allowed")
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "watch sync", NotificationManager.IMPORTANCE_MIN).apply {
                setSound(null, null)
                setShowBadge(false)
            },
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_sync)
            .setContentTitle("watch sync")
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "sync"
        private const val NOTIFICATION_ID = 1

        fun setRunning(context: Context, run: Boolean) {
            val intent = Intent(context, FallbackSyncService::class.java)
            // Without this permission Android ends the whole app for trying.
            val allowed = context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            if (run && !allowed) {
                PacketLog.note("fallback not allowed")
            } else if (run) {
                runCatching { context.startForegroundService(intent) }
                    .onFailure { PacketLog.note("fallback start refused: ${it.message}") }
            } else {
                context.stopService(intent)
            }
        }
    }
}
