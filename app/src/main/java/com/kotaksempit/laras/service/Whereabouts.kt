package com.kotaksempit.laras.service

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import com.kotaksempit.laras.protocol.LatLon
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private const val WAIT_MS = 10_000L
private const val RECENT_MS = 3_600_000L

/** Whether Android lets us ask where the phone is, at least roughly. */
fun mayLocatePhone(context: Context): Boolean = context.checkSelfPermission(ACCESS_COARSE_LOCATION) == PERMISSION_GRANTED

/** Roughly where the phone is now, or was within the last hour; null if that cannot be told. Keep it out of logs and storage. */
@SuppressLint("MissingPermission")
suspend fun phonePosition(context: Context): LatLon? {
    val manager = context.getSystemService(LocationManager::class.java) ?: return null
    if (!mayLocatePhone(context) || !manager.isLocationEnabled) return null
    val providers = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER).filter { it in manager.allProviders && manager.isProviderEnabled(it) }
    val now = providers.firstOrNull()?.let { provider -> withTimeoutOrNull(WAIT_MS) { manager.current(context, provider) } }
    val found = now ?: providers.firstNotNullOfOrNull { p ->
        runCatching { manager.getLastKnownLocation(p) }.getOrNull()?.takeIf { it.elapsedRealtimeAgeMillis < RECENT_MS }
    }
    return found?.let { LatLon(it.latitude, it.longitude) }
}

@SuppressLint("MissingPermission")
private suspend fun LocationManager.current(context: Context, provider: String): Location? = suspendCancellableCoroutine { c ->
    val stop = CancellationSignal()
    c.invokeOnCancellation { stop.cancel() }
    try {
        getCurrentLocation(provider, stop, context.mainExecutor) { if (c.isActive) c.resume(it) }
    } catch (_: SecurityException) { // taken away just now
        c.resume(null)
    }
}
