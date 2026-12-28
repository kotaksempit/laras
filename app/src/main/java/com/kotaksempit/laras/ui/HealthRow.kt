package com.kotaksempit.laras.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.health.HealthStatus
import com.kotaksempit.laras.health.WRITE_RUNS
import com.kotaksempit.laras.health.WRITE_STEPS
import com.kotaksempit.laras.health.healthStatus
import com.kotaksempit.laras.health.mayWriteRuns
import kotlinx.coroutines.launch

/** One switch for everything that goes to Health Connect. Sends whatever Android allows, and says what that is. */
@Composable
fun HealthRow() {
    val context = LocalContext.current
    var status by remember { mutableStateOf(healthStatus(context)) }
    LifecycleResumeEffect(context) { // it may have been installed or updated meanwhile
        status = healthStatus(context)
        onPauseOrDispose { }
    }
    val steps by remember { Watch.stepsToHealth }.collectAsState(initial = false)
    val runs by remember { Watch.runsToHealth }.collectAsState(initial = false)
    val on = steps || runs
    var hint by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun granted(): Set<String> = runCatching {
        HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions()
    }.getOrDefault(emptySet())

    /** True if everything is allowed. */
    fun use(granted: Set<String>): Boolean {
        val maySteps = WRITE_STEPS in granted
        val mayRuns = mayWriteRuns(granted)
        Watch.act { Watch.setHealth(steps = maySteps, runs = mayRuns) }
        return maySteps && mayRuns
    }

    val ask = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        scope.launch {
            hint = if (use(granted())) null else "not everything is allowed. you can change that in health connect's settings"
        }
    }
    val turnOn: () -> Unit = {
        scope.launch {
            hint = null
            val all = WRITE_RUNS + WRITE_STEPS
            if (granted().containsAll(all)) use(all) else ask.launch(all)
        }
    }
    LineRow {
        RowLabel("health connect", healthNote(status, steps, runs, hint))
        if (status == HealthStatus.Ready) {
            Spacer(Modifier.width(16.dp))
            PillSwitch(on) { wanted ->
                if (wanted) {
                    turnOn()
                } else {
                    hint = "records already sent stay in health connect"
                    Watch.act { Watch.setHealth(steps = false, runs = false) }
                }
            }
        }
    }
    if (status == HealthStatus.Ready && on && !(steps && runs)) {
        TextAction(if (runs) "add steps" else "add runs", Tone.Secondary, size = 16, onClick = turnOn)
        Spacer(Modifier.height(10.dp))
    }
}
