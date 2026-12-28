package com.kotaksempit.laras.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.kotaksempit.laras.BuildConfig
import com.kotaksempit.laras.update.UpdateState
import com.kotaksempit.laras.update.Updates
import kotlinx.coroutines.launch

/** Slides up when there is a newer version, and stays until it is installed or not wanted. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateSheet(updates: Updates) {
    val open by updates.open.collectAsState()
    val now by updates.state.collectAsState()
    val state = now as? UpdateState.Of
    if (!open || state == null) return

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { updates.back() } }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val loading = state is UpdateState.Loading // only `cancel` ends that
    ModalBottomSheet(
        onDismissRequest = updates::close, sheetState = sheet, sheetGesturesEnabled = !loading,
        containerColor = PANEL, contentColor = Ink.Primary, scrimColor = Color.Black.copy(alpha = 0.7f), dragHandle = null,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !loading, shouldDismissOnClickOutside = !loading),
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 24.dp, bottom = 16.dp)) {
            Text("update to ${state.release.version}", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Hint(updateLine(state, BuildConfig.VERSION_NAME), if (state is UpdateState.Offered || loading) Ink.Muted else Ink.Primary)
            if (state is UpdateState.Loading) Progress(state.bytes.toFloat() / state.release.size)
            if (state.release.notes.isNotEmpty()) {
                Column(Modifier.padding(top = 16.dp).weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    Text(state.release.notes, fontSize = 16.sp, lineHeight = 1.45.em, color = Ink.Strong)
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 18.dp)) {
                when (state) {
                    is UpdateState.Offered -> BottomWord("update", Tone.Primary, onClick = updates::update)
                    is UpdateState.Failed -> BottomWord("try again", Tone.Primary, onClick = updates::update)
                    is UpdateState.Allow -> BottomWord("continue", Tone.Primary, onClick = updates::allow)
                    is UpdateState.Ready -> BottomWord("install", Tone.Primary, onClick = updates::install)
                    is UpdateState.Loading -> Unit
                }
                Spacer(Modifier.weight(1f))
                Box(Modifier.alignByBaseline()) {
                    if (loading) TextAction("cancel", Tone.Dim, onClick = updates::cancel)
                    else TextAction("not now", Tone.Dim) { scope.launch { sheet.hide() }.invokeOnCompletion { updates.notNow() } }
                }
            }
        }
    }
}

@Composable
private fun Progress(part: Float) = Box(Modifier.padding(top = 14.dp).fillMaxWidth().height(2.dp).background(Ink.Divider)) {
    Box(Modifier.fillMaxWidth(part.coerceIn(0f, 1f)).fillMaxHeight().background(Ink.Primary))
}
