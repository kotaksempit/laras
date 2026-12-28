package com.kotaksempit.laras

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.kotaksempit.laras.ui.AlarmScreen
import com.kotaksempit.laras.ui.CityPicker
import com.kotaksempit.laras.ui.DebugScreen
import com.kotaksempit.laras.ui.HomeScreen
import com.kotaksempit.laras.ui.MenuItem
import com.kotaksempit.laras.ui.LarasTheme
import com.kotaksempit.laras.ui.PairScreen
import com.kotaksempit.laras.ui.PlainTimerScreen
import com.kotaksempit.laras.ui.RunsScreen
import com.kotaksempit.laras.ui.SettingsScreen
import com.kotaksempit.laras.ui.WelcomeScreen
import com.kotaksempit.laras.ui.AboutYouScreen
import com.kotaksempit.laras.ui.StatusScreen
import com.kotaksempit.laras.ui.StepsScreen
import com.kotaksempit.laras.ui.TideScreen
import com.kotaksempit.laras.ui.TimeScreen
import com.kotaksempit.laras.ui.TimerScreen
import com.kotaksempit.laras.ui.UpdateSheet
import com.kotaksempit.laras.ui.alarmMenuLabel

enum class Screen { Home, Time, Alarm, Timer, Tide, Steps, Runs, Status, CityPicker, Settings, Debug, AddWatch }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val bars = SystemBarStyle.dark(Color.TRANSPARENT) // the app is dark whatever the phone is
        enableEdgeToEdge(bars, bars)
        super.onCreate(savedInstanceState)
        Watch.init(applicationContext)
        setContent {
            val gray by remember { Watch.gray }.collectAsState(initial = false)
            LarasTheme(gray) {
                val app by Watch.state.collectAsState()
                if (app.loaded) App(app)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        Watch.setUiVisible(true)
    }

    override fun onStop() {
        Watch.setUiVisible(false)
        super.onStop()
    }
}

/** An older version of the app kept something else in this place. */
private val textOnly = Saver<String, Any>(save = { it }, restore = { it as? String })

@Composable
private fun App(app: AppState) {
    val state = app.selected
    if (state == null) {
        if (app.welcomeDue) WelcomeScreen() else PairScreen(first = true, onBack = null, onPaired = {})
        return
    }
    app.aboutDue?.let { return AboutYouScreen(it) }
    var screen by rememberSaveable { mutableStateOf(Screen.Home) }
    // A module belongs to one watch: start over when another becomes selected, e.g. after "forget".
    var shown by rememberSaveable(stateSaver = textOnly) { mutableStateOf(state.id.key) }
    if (shown != state.id.key) {
        shown = state.id.key
        if (screen != Screen.AddWatch) screen = Screen.Home // that page has something to say about it
    }
    val home = { screen = Screen.Home }
    // Adding a module = one line here.
    fun menu(of: WatchUiState) = listOfNotNull(
        MenuItem("time") { screen = Screen.Time },
        MenuItem(alarmMenuLabel(of.model)) { screen = Screen.Alarm },
        MenuItem("timer") { screen = Screen.Timer },
        if (of.model.showsTides) MenuItem("tide") { screen = Screen.Tide } else null,
        if (of.model.countsSteps) MenuItem("steps") { screen = Screen.Steps } else null,
        if (of.model.recordsRuns) MenuItem("runs") { screen = Screen.Runs } else null,
        if (of.model.enoughLight != null) MenuItem("status") { screen = Screen.Status } else null,
        MenuItem("settings") { screen = Screen.Settings },
    )
    when (screen) {
        Screen.Home -> {
            HomeScreen(
                app, state, ::menu,
                onSelect = { Watch.act { Watch.select(it) } },
                onAdd = {
                    Watch.seenPairingNews()
                    screen = Screen.AddWatch
                },
                onDebug = { screen = Screen.Debug },
            )
            Watch.updates?.let { updates ->
                val lifecycle = LocalLifecycleOwner.current.lifecycle
                LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { updates.atHome() } }
                UpdateSheet(updates)
            }
        }
        Screen.Time -> TimeScreen(state, onPickCity = { screen = Screen.CityPicker }, onBack = home)
        Screen.Alarm -> AlarmScreen(state, home)
        Screen.Timer -> if (state.model.timerSlots > 1) TimerScreen(state, home) else PlainTimerScreen(state, home)
        Screen.Tide -> TideScreen(state, home)
        Screen.Steps -> StepsScreen(state, home)
        Screen.Runs -> RunsScreen(state, home)
        Screen.Status -> StatusScreen(state, home)
        Screen.CityPicker -> CityPicker(state.id) { screen = Screen.Time }
        Screen.Settings -> SettingsScreen(app, state, home)
        Screen.Debug -> DebugScreen(state, home)
        Screen.AddWatch -> PairScreen(first = false, onBack = home, onPaired = home)
    }
}
