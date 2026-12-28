package com.kotaksempit.laras.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.protocol.Setting

private enum class OfWatch { Name, Picture, Display, Notifications, Finder, Hands }

/** What belongs to one watch only. */
@Composable
fun WatchPage(state: WatchUiState, onBack: () -> Unit) {
    var confirmForget by remember { mutableStateOf(false) }
    var page by rememberSaveable { mutableStateOf<OfWatch?>(null) }
    val close = { page = null }
    when (page) {
        OfWatch.Name -> return NameScreen(state, close)
        OfWatch.Picture -> return WatchPictureScreen(state, close)
        OfWatch.Display -> return DisplaySettings(state, close)
        OfWatch.Notifications -> return NotificationSettings(state, close)
        OfWatch.Finder -> return FinderScreen(state, close)
        OfWatch.Hands -> return HandsScreen(state, close)
        null -> Unit
    }
    val here = listOf(Setting.LINK_MINUTES).filter { it in state.model.settings }
    if (here.isNotEmpty()) WhenConnected(state) { readUntilTold(state, here) }
    ModuleScaffold("settings › ${state.name}", onBack, besideBack = if (here.isEmpty()) null else ({ SettingsNote(state, here) })) {
        PageRow("name", "what this app calls the watch") { page = OfWatch.Name }
        PageRow("watch picture", "what the main page shows of this watch") { page = OfWatch.Picture }
        displayTitle(state.model).let { (title, note) -> PageRow(title, note) { page = OfWatch.Display } }
        if (state.model.showsMessages) PageRow("notifications", "from the phone, and what the watch beeps for") { page = OfWatch.Notifications }
        LineRow {
            RowLabel("auto sync", autoSyncNote(state.model, waiting = state.pending.autoAdjust != null))
            Spacer(Modifier.width(16.dp))
            PillSwitch(state.snapshot.autoAdjust != false) { on -> Watch.act { Watch.runner(state.id).setAutoAdjust(on) } }
        }
        if (here.isNotEmpty()) LinkRow(state)
        PageRow("phone finder", "lets the watch ring this phone") { page = OfWatch.Finder }
        if (state.model.hands.isNotEmpty()) PageRow("hands", "put them right if they are off") { page = OfWatch.Hands }
        LineRow(onClick = {
            if (confirmForget) {
                Watch.act { Watch.forget(state.id) } // this screen goes away
            } else {
                confirmForget = true
            }
        }) {
            RowLabel(
                when {
                    confirmForget -> "tap again to forget"
                    state.snapshot.needsRepair -> "pair again"
                    else -> "forget ${state.name}"
                },
                forgetNote(state.model, state.snapshot.needsRepair),
            )
        }
    }
}
