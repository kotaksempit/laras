package com.kotaksempit.laras.ui

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.POST_NOTIFICATIONS
import android.content.pm.PackageManager.PERMISSION_GRANTED
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.service.mayFollowPhone
import kotlinx.coroutines.flow.first

/** The switch for following the phone during runs, and the steps Android asks for. */
@Composable
fun PathRow() {
    val context = LocalContext.current
    val on by remember { Watch.recordPath }.collectAsState(initial = false)
    var hint by rememberSaveable { mutableStateOf<String?>(null) }
    var asking by rememberSaveable { mutableStateOf(false) }
    val turnOn = {
        asking = false
        hint = null
        Watch.act { Watch.setRecordPath(true) }
    }
    val refused = {
        asking = false
        hint = "not allowed. in android's settings for this app, location must be \"allow all the time\" and precise"
    }
    val askAlways = rememberLauncherForActivityResult(RequestPermission()) { if (mayFollowPhone(context)) turnOn() else refused() }
    val askPrecise = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        when {
            mayFollowPhone(context) -> turnOn()
            context.checkSelfPermission(ACCESS_FINE_LOCATION) == PERMISSION_GRANTED -> askAlways.launch(ACCESS_BACKGROUND_LOCATION)
            else -> refused()
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (Watch.recordPath.first() && !mayFollowPhone(context)) {
                Watch.setRecordPath(false)
                hint = "turned off: location is no longer allowed all the time"
            }
        }
    }
    LineRow {
        RowLabel(
            "record path",
            if (on || asking) "carry the phone. indoors, the watch measures the distance itself" else "the phone notes where you run",
        )
        PillSwitch(on || asking) { wanted ->
            when {
                !wanted -> {
                    asking = false
                    hint = null
                    Watch.act { Watch.setRecordPath(false) }
                }
                mayFollowPhone(context) -> turnOn()
                else -> asking = true
            }
        }
    }
    // What appears here may be below the screen.
    val end = remember { BringIntoViewRequester() }
    LaunchedEffect(asking, hint) {
        if (asking || hint != null) {
            withFrameNanos { } // once it has been laid out
            end.bringIntoView()
        }
    }
    Column(Modifier.bringIntoViewRequester(end)) {
        if (asking) {
            Hint(
                "the phone's position is used only while a run is under way on the watch, and stays on this phone. " +
                    "android asks twice: choose \"precise\" and \"while using the app\", then \"allow all the time\", " +
                    "because runs start on the watch while this app is closed.",
            )
            TextAction("continue") {
                askPrecise.launch(arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION, POST_NOTIFICATIONS))
            }
        }
        hint?.let { Hint(it) }
        if (asking || hint != null) Spacer(Modifier.height(14.dp))
    }
}
