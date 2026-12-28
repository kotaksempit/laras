package com.kotaksempit.laras.ui

import android.app.Activity
import android.media.AudioManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.service.PhoneFinder
import com.kotaksempit.laras.service.RingTone
import com.kotaksempit.laras.service.phonesToneName
import com.kotaksempit.laras.service.ringTones
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** [all] of the phone, and the name of its [own] ring tone. */
private class Tones(val all: List<RingTone>, val own: String?)

/** How to let the watch ring this phone, and with what. */
@Composable
fun FinderScreen(state: WatchUiState, onBack: () -> Unit) {
    val context = LocalContext.current
    var choosing by rememberSaveable { mutableStateOf(false) }
    var chosen by remember { mutableStateOf(PhoneFinder.tone(context)) }
    val tones by produceState<Tones?>(null) { value = withContext(Dispatchers.IO) { Tones(ringTones(context), phonesToneName(context)) } }
    val title = "settings › ${state.name} › phone finder"
    if (choosing) {
        return ToneScreen(title, tones, chosen, { choosing = false }) {
            chosen = it
            PhoneFinder.setTone(context, it)
        }
    }
    val ringing by PhoneFinder.ringing.collectAsState()
    LifecycleStartEffect(Unit) { onStopOrDispose { PhoneFinder.endTrial() } }
    ModuleScaffold(title, onBack, besideBack = {
        WordsThen {
            if (ringing) {
                BottomWord("stop", Tone.Primary) { PhoneFinder.stop() }
            } else {
                BottomWord("try it", Tone.Primary) { PhoneFinder.ring(context, trial = true) }
            }
        }
    }) {
        Text("let the watch\nring this phone", fontSize = 30.sp, lineHeight = 1.1.em, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Hint("as loud as it can, also when the phone is muted")
        Spacer(Modifier.height(18.dp))
        finderSteps(state.model).forEachIndexed { i, (what, note) -> Step(i + 1, what, note) }
        LineRow(onClick = { choosing = true }) {
            RowLabel("tone", "the same for all your watches")
            Spacer(Modifier.width(16.dp))
            tones?.let { Text(toneName(chosen, it.all, it.own), fontSize = 16.sp, color = Ink.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 190.dp)) }
            OpensPage()
        }
    }
}

@Composable
private fun ColumnScope.Step(n: Int, what: String, note: String) {
    HorizontalDivider(color = Ink.Divider, thickness = 1.dp)
    Row(Modifier.fillMaxWidth().padding(vertical = 11.dp)) {
        Text("$n", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ink.Dim, modifier = Modifier.width(30.dp).alignByBaseline())
        Column(Modifier.weight(1f).alignByBaseline()) {
            Text(what, fontSize = 17.sp, lineHeight = 1.25.em, fontWeight = FontWeight.SemiBold)
            Hint(note)
        }
    }
}

/** A tap on a tone plays it and takes it. */
@Composable
private fun ToneScreen(parent: String, tones: Tones?, chosen: String?, onBack: () -> Unit, onChoose: (String?) -> Unit) {
    val context = LocalContext.current
    var tap by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var silent by remember { mutableStateOf(false) }
    LaunchedEffect(tap) {
        while (PhoneFinder.playsSample) delay(200) // it says nothing when it is over
        playing = false
    }
    LifecycleStartEffect(Unit) { onStopOrDispose { PhoneFinder.endSample() } }
    val activity = context as? Activity // so that the volume keys change how loud these are
    DisposableEffect(activity) {
        val before = activity?.volumeControlStream
        activity?.volumeControlStream = AudioManager.STREAM_MUSIC
        onDispose { before?.let { activity.volumeControlStream = it } }
    }
    val choose = { uri: String? ->
        onChoose(uri)
        silent = !PhoneFinder.playSample(context, uri)
        playing = !silent
        tap++
    }
    ModuleScaffold("$parent › tone", onBack, scroll = false, besideBack = {
        WordAndMessage(
            "stop", if (silent) Message("turn the volume up to hear it") else null,
            if (playing) Tone.Primary else Tone.Dim, enabled = playing,
        ) { PhoneFinder.endSample() }
    }) {
        if (tones == null) return@ModuleScaffold
        val known = tones.all.indexOfFirst { it.uri == chosen }
        val list = rememberLazyListState(initialFirstVisibleItemIndex = (known - 2).coerceAtLeast(0))
        LazyColumn(Modifier.weight(1f).fillMaxWidth().fadesBelow(list.canScrollForward), state = list) {
            item { ToneRow("the phone's ring tone", tones.own, known < 0) { choose(null) } }
            items(tones.all, key = { it.uri }) { t -> ToneRow(t.name, null, t.uri == chosen) { choose(t.uri) } }
        }
    }
}

@Composable
private fun ToneRow(name: String, note: String?, chosen: Boolean, onClick: () -> Unit) = Column {
    HorizontalDivider(color = Ink.Divider, thickness = 1.dp)
    Row(Modifier.fillMaxWidth().selectable(chosen, role = Role.RadioButton, onClick = onClick).padding(vertical = 12.dp)) {
        Text(
            name, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = if (chosen) Ink.Primary else Ink.Muted,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).alignByBaseline(),
        )
        note?.let {
            Spacer(Modifier.width(12.dp))
            Text(it, fontSize = 12.sp, color = Ink.Muted, maxLines = 1, modifier = Modifier.alignByBaseline())
        }
    }
}
