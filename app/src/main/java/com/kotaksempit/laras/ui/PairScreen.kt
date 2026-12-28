package com.kotaksempit.laras.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothManager
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kotaksempit.laras.PairingNews
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.ble.PacketLog
import com.kotaksempit.laras.protocol.WatchModel
import com.kotaksempit.laras.service.Paired
import kotlinx.coroutines.delay

/** What the watch picked in Android's dialog is, by the name it advertises; null if that cannot be read. */
@SuppressLint("MissingPermission") // pairing only starts once BLUETOOTH_CONNECT is granted
private fun modelOf(context: Context, info: AssociationInfo): WatchModel? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        val found = info.associatedDevice?.bleDevice
        WatchModel.fromName(found?.scanRecord?.deviceName ?: found?.device?.name)?.let { return it }
    }
    val mac = info.deviceMacAddress?.toString()?.uppercase() ?: return null
    val adapter = context.getSystemService(BluetoothManager::class.java).adapter
    return WatchModel.fromName(adapter.getRemoteDevice(mac).name)
}

private val LOOKING = Message("looking for the watch…", Sign.Going)

/** Pairs any supported watch; which one is worked out from the watch that is found. [first]: there is none yet. */
@Composable
fun PairScreen(first: Boolean, onBack: (() -> Unit)?, onPaired: () -> Unit) {
    val context = LocalContext.current
    /** What happens before Android has found one. */
    var status by remember { mutableStateOf<Message?>(null) }
    val news by Watch.pairingNews.collectAsState()
    LaunchedEffect(news) { if ((news as? PairingNews.Done)?.paired is Paired.Added) onPaired() }
    val message = status ?: news?.let(::pairingMessage)
    LaunchedEffect(message) {
        if (message?.sign != Sign.Failed) return@LaunchedEffect
        delay(MESSAGE_MS)
        status = null
        Watch.seenPairingNews()
    }

    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        if (it.resultCode != Activity.RESULT_OK && status == LOOKING) status = null // closed
    }

    fun associate() {
        val cdm = context.getSystemService(CompanionDeviceManager::class.java)
        // A watch paired already may be found first, so then there is a list to choose from.
        val request = AssociationRequest.Builder().setSingleDevice(first).apply {
            WatchModel.entries.forEach { addDeviceFilter(BluetoothLeDeviceFilter.Builder().setNamePattern(it.namePattern).build()) }
        }.build()
        Watch.seenPairingNews()
        status = LOOKING
        runCatching { cdm.associate(request, context.mainExecutor, object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(intentSender: IntentSender) {
                chooser.launch(IntentSenderRequest.Builder(intentSender).build())
            }

            override fun onAssociationCreated(associationInfo: AssociationInfo) {
                val model = modelOf(context, associationInfo)
                status = null
                Watch.paired(associationInfo, model)
            }

            override fun onFailure(error: CharSequence?) {
                PacketLog.note("pairing: $error")
                status = notFoundMessage(error?.toString())
            }
        }) }.onFailure {
            PacketLog.note("pairing: not started, ${it.javaClass.simpleName}")
            status = Message("android could not look for a watch. try again", Sign.Failed)
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) associate() else status = Message("bluetooth permission is needed", Sign.Failed)
    }

    ModuleScaffold(if (first) "pair a watch" else "add watch", onBack, besideBack = {
        WordAndMessage("pair watch", message, Tone.Primary) {
            if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
                associate()
            } else {
                permission.launch(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }
    }) {
        Hint("first on the watch, then tap pair watch")
        WatchModel.entries.forEach { model ->
            Spacer(Modifier.height(14.dp))
            Text(model.displayName, color = Ink.Primary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Hint(pairStep(model))
        }
        Spacer(Modifier.height(18.dp))
        Hint("pairing here disconnects the watch from casio's app", Ink.Dim)
    }
}
