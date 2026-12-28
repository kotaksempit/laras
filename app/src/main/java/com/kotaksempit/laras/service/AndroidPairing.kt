package com.kotaksempit.laras.service

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.companion.CompanionDeviceManager
import android.companion.ObservingDevicePresenceRequest
import android.content.Context
import android.os.Build
import com.kotaksempit.laras.ble.PacketLog
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

private const val NO_BOND_MS = 5_000L

@SuppressLint("MissingPermission")
class AndroidPairing(private val context: Context) : PairingSystem {
    private val cdm get() = context.getSystemService(CompanionDeviceManager::class.java)

    override fun associations(address: String): List<Int> =
        cdm.myAssociations.filter { it.deviceMacAddress?.toString().equals(address, ignoreCase = true) }.map { it.id }

    override fun disassociate(association: Int) = attempt("disassociate") { cdm.disassociate(association) }

    override fun removeBond(association: Int) = attempt("remove bond") {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) cdm.removeBond(association)
    }

    override suspend fun awaitNoBond(address: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return
        val device = context.getSystemService(BluetoothManager::class.java).adapter.getRemoteDevice(address)
        withTimeoutOrNull(NO_BOND_MS) { while (device.bondState != BluetoothDevice.BOND_NONE) delay(100) }
    }

    override fun observe(association: Int, address: String) = attempt("observe") {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            cdm.startObservingDevicePresence(ObservingDevicePresenceRequest.Builder().setAssociationId(association).build())
        } else {
            @Suppress("DEPRECATION")
            cdm.startObservingDevicePresence(address)
        }
    }

    private fun attempt(what: String, block: () -> Unit) {
        runCatching(block).onFailure { PacketLog.note("pairing: $what, ${it.javaClass.simpleName}") }
    }
}
