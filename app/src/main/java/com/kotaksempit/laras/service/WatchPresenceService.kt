package com.kotaksempit.laras.service

import android.companion.AssociationInfo
import android.companion.CompanionDeviceManager
import android.companion.CompanionDeviceService
import android.companion.DevicePresenceEvent
import android.os.Build
import androidx.annotation.RequiresApi
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.ble.PacketLog

/**
 * Woken by the system when an associated watch starts advertising. The session runs in [Watch.scope],
 * not a service scope, so the system unbinding us mid-sync does not cancel it.
 */
class WatchPresenceService : CompanionDeviceService() {

    override fun onCreate() {
        super.onCreate()
        Watch.init(applicationContext)
    }

    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    override fun onDevicePresenceEvent(event: DevicePresenceEvent) {
        PacketLog.note("presence event=${event.event} id=${event.associationId}")
        if (event.event != DevicePresenceEvent.EVENT_BLE_APPEARED && event.event != DevicePresenceEvent.EVENT_BT_CONNECTED) return
        val info = getSystemService(CompanionDeviceManager::class.java).myAssociations
            .firstOrNull { it.id == event.associationId } ?: return
        appeared(info)
    }

    @Deprecated("Replaced by onDevicePresenceEvent on API 36+")
    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        PacketLog.note("device appeared id=${associationInfo.id}")
        appeared(associationInfo)
    }

    private fun appeared(info: AssociationInfo) {
        Watch.onAppeared(info.deviceMacAddress?.toString() ?: return)
    }
}
