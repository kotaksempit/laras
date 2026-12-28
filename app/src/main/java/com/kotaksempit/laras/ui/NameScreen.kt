package com.kotaksempit.laras.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.ImeAction
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.data.WATCH_NAME

/** What the app calls this watch. The watch itself does not get to know. */
@Composable
fun NameScreen(state: WatchUiState, onBack: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(state.name) }
    val changed = name.trim() != state.name
    ModuleScaffold("settings › ${state.name} › name", onBack, besideBack = {
        WordsThen {
            BottomWord("save", if (changed) Tone.Primary else Tone.Dim, enabled = changed) {
                Watch.act { Watch.rename(state.id, name) }
                onBack()
            }
        }
    }) {
        LineField(name, state.model.displayName, 28, action = ImeAction.Done) { name = shortName(it, WATCH_NAME) }
        Hint("this watch is a ${state.model.displayName}. leave it empty to call it that again")
    }
}
