package com.kotaksempit.laras.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.kotaksempit.laras.AppState
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.WatchUiState

private enum class Page { Watch, Units, Profile, Calls, About }

/** First the page of the selected watch, then what is the same for all watches. */
@Composable
fun SettingsScreen(app: AppState, state: WatchUiState, onBack: () -> Unit) {
    val reliable by Watch.fallbackMode.collectAsState(initial = false)
    val gray by remember { Watch.gray }.collectAsState(initial = false)
    val shared = sharedFrom(app.watches, state)

    var page by rememberSaveable { mutableStateOf<Page?>(null) }
    val close = { page = null }
    when (page.takeIf { shared != null || it == Page.Watch || it == Page.About }) {
        Page.Watch -> return WatchPage(state, close)
        Page.Units -> return UnitSettings(shared!!, close)
        Page.Profile -> return ProfileScreen(shared!!, close)
        Page.Calls -> return CallsAndApps(shared!!, close)
        Page.About -> return AboutScreen(app.watches.map { it.model.displayName }, close)
        null -> Unit
    }

    ModuleScaffold(
        "settings",
        onBack,
        besideBack = { Box(Modifier.weight(1f).alignByBaseline()) { MenuWord("about", Tone.Dim, Modifier.clickable { page = Page.About }) } },
    ) {
        PageRow(state.name, watchPageNote(state.model)) { page = Page.Watch }
        PartTitle("all watches")
        if (shared != null) {
            PageRow("units & time", "24-hour time, distance, height, weight, calories and tide") { page = Page.Units }
            PageRow("profile", "height, weight, birth date, wrist and sex") { page = Page.Profile }
            if (shared.model.showsMessages) PageRow("calls & apps", "what the phone sends to the watch") { page = Page.Calls }
        }
        if (app.watches.any { it.model.countsSteps || it.model.recordsRuns }) HealthRow()
        OptionRow(
            "background mode", listOf("quiet", "reliable"), if (reliable) 1 else 0,
            note = if (reliable) "keeps running, with a notification" else "android wakes the app for the watch",
        ) { Watch.act { Watch.setFallbackMode(it == 1) } }
        OptionRow("background color", listOf("black", "gray"), if (gray) 1 else 0, note = "black saves power on an oled screen") {
            Watch.act { Watch.setGray(it == 1) }
        }
    }
}

@Composable
fun PageRow(label: String, note: String, onOpen: () -> Unit) = LineRow(onClick = onOpen) {
    RowLabel(label, note)
    OpensPage()
}
