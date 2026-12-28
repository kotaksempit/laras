package com.kotaksempit.laras.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.data.OnWatch
import com.kotaksempit.laras.data.Preset
import com.kotaksempit.laras.data.Presets
import com.kotaksempit.laras.data.onWatch
import com.kotaksempit.laras.data.storeJson
import com.kotaksempit.laras.protocol.MOST_REPEATS
import com.kotaksempit.laras.protocol.TIMER_NAME
import com.kotaksempit.laras.protocol.TIMER_SLOTS
import com.kotaksempit.laras.protocol.TimerSet
import com.kotaksempit.laras.protocol.WatchTimer
import com.kotaksempit.laras.protocol.asSent
import com.kotaksempit.laras.protocol.cleanTimerName
import kotlinx.serialization.Serializable
import java.util.UUID

/** A preset being edited, with the timer that is open, if any. Survives the screen being turned. */
@Serializable
private data class Draft(val preset: Preset, val saved: Preset?, val timer: TimerDraft? = null)

/** [index] is one past the end for a new timer. */
@Serializable
private data class TimerDraft(val index: Int, val name: String, val minutes: String, val seconds: String)

private fun timerDraft(timers: List<WatchTimer>, index: Int): TimerDraft {
    val t = timers.getOrNull(index) ?: return TimerDraft(index, "", "", "")
    return TimerDraft(index, t.name, "${t.seconds / 60}", "%02d".format(t.seconds % 60))
}

private val draftSaver = Saver<Draft?, String>(
    save = { storeJson.encodeToString(it) },
    restore = { storeJson.decodeFromString<Draft?>(it) },
)

private fun newDraft(set: TimerSet) = Draft(Preset(UUID.randomUUID().toString(), "", set), saved = null)

/** Presets on the phone, and which of them is on the watch. */
@Composable
fun TimerScreen(state: WatchUiState, onBack: () -> Unit) {
    val runner = Watch.runner(state.id)
    val stored = remember(state.id) { Watch.presets.map { it.on(state.id) } }
    val presets = stored.collectAsState(initial = null).value ?: return
    val sending by runner.sendingTimers.collectAsState()
    var draft by rememberSaveable(stateSaver = draftSaver) { mutableStateOf<Draft?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, state.connected) {
        if (!state.connected) return@LaunchedEffect
        // Again on every return to the app: the timer may have been changed on the watch.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { Watch.act { runner.readTimers() } }
    }

    val d = draft
    when {
        d == null -> PresetList(state, presets, sending > 0, onEdit = { draft = it }, onBack)
        d.timer == null -> PresetEditor(d, onChange = { draft = it }, onClose = { draft = null })
        else -> TimerEditor(d, d.timer) { draft = it }
    }
}

@Composable
private fun PresetList(state: WatchUiState, presets: Presets, sending: Boolean, onEdit: (Draft) -> Unit, onBack: () -> Unit) {
    val on = onWatch(state.snapshot.timers, presets)
    fun name(set: TimerSet) = presets.holding(set)?.let(::presetTitle) ?: timersLine(set)
    val waiting = state.pending.timers?.let(::name)
    var asked by remember { mutableStateOf<TimerSet?>(null) }
    LaunchedEffect(state.pending.timers) { state.pending.timers?.let { asked = it } }
    val there = asked != null && state.pending.timers == null && state.snapshot.timers == asked
    LaunchedEffect(there) {
        if (there) {
            delay(MESSAGE_MS)
            asked = null
        }
    }
    val arrived = asked?.takeIf { there }?.let(::name)

    ModuleScaffold(
        "timer",
        onBack,
        besideBack = {
            val message = timerMessage(waiting, state.connected, sending, arrived)
            if (message == null) {
                WordAndMessage("new preset", null) { onEdit(newDraft(TimerSet(emptyList()))) }
            } else {
                Messages {
                    MessageLine(message)
                    if (waiting != null && !sending) {
                        TextAction("don't send", Tone.Secondary, size = 14) { Watch.act { Watch.runner(state.id).dropTimers() } }
                    }
                }
            }
        },
    ) {
        BigName(onWatchTitle(on))
        val timers = state.snapshot.timers.takeIf { on !is OnWatch.Unknown && on !is OnWatch.Empty }
        Hint(listOfNotNull("on the watch", timers?.let(::timersLine)).joinToString(" · "))
        if (on is OnWatch.Older) Hint("changed since it was sent", Ink.Strong)
        if (on is OnWatch.Other) TextAction("save as preset", Tone.Secondary, size = 18) { onEdit(newDraft(on.set)) }
        Spacer(Modifier.height(28.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Hint("presets")
            val away = awayMessage(state)
            if (away != null) Hint(away.text, Ink.Dim) else if (presets.list.isNotEmpty()) Hint("sending stops a running timer", Ink.Dim)
        }
        if (presets.list.isEmpty()) Hint("none yet", Ink.Dim)
        Spacer(Modifier.height(6.dp))
        presets.list.forEach { p ->
            LineRow {
                Column(Modifier.weight(1f).clickableNoRipple { onEdit(Draft(p, saved = p)) }) {
                    Text(presetTitle(p), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Hint(durationText(p.set.totalSeconds))
                }
                Spacer(Modifier.width(16.dp))
                TextAction("send", size = 20, enabled = !sending) { Watch.act { Watch.sendPreset(state.id, p) } }
            }
        }
    }
}

@Composable
private fun PresetEditor(draft: Draft, onChange: (Draft) -> Unit, onClose: () -> Unit) {
    val p = draft.preset
    val set = p.set
    var leaving by remember(draft) { mutableStateOf(false) }
    var deleting by remember(draft) { mutableStateOf(false) }
    fun change(set: TimerSet) = onChange(draft.copy(preset = p.copy(set = set)))
    val changed = if (draft.saved == null) p.name.isNotEmpty() || set.timers.isNotEmpty() else p != draft.saved

    ModuleScaffold(if (draft.saved == null) "timer › new preset" else "timer › preset", onBack = {
        when {
            deleting -> deleting = false
            changed && !leaving -> leaving = true
            else -> onClose()
        }
    }, besideBack = {
        val ready = set.timers.isNotEmpty()
        when {
            leaving -> LeavingMessage { leaving = false }
            deleting -> DeleteQuestion("the watch keeps what it has") {
                Watch.act { Watch.deletePreset(p.id) }
                onClose()
            }
            else -> WordsThen {
                BottomWord("save", if (ready) Tone.Primary else Tone.Dim, enabled = ready) {
                    Watch.act { Watch.savePreset(p.copy(name = p.name.trim())) }
                    onClose()
                }
                if (draft.saved != null) BottomWord("delete", Tone.Secondary) { deleting = true }
            }
        }
    }) {
        LineField(p.name, "name", 28, action = ImeAction.Done) { onChange(draft.copy(preset = p.copy(name = shortName(it, PRESET_NAME)))) }
        Hint(if (set.timers.isEmpty()) "add up to $TIMER_SLOTS timers" else "${durationText(set.totalSeconds)} in total")
        Spacer(Modifier.height(20.dp))
        val shown = set.asSent().timers
        ReorderableRows(shown.size, onMove = { from, to -> change(set.copy(timers = set.timers.moved(from, to))) }) { i, modifier, handle ->
            LineRow(onClick = { onChange(draft.copy(timer = timerDraft(set.timers, i))) }, modifier) {
                Text(shown[i].name, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(durationText(shown[i].seconds), fontSize = 20.sp, color = Ink.Secondary)
                handle()
            }
        }
        if (set.timers.size < TIMER_SLOTS) {
            LineRow(onClick = { onChange(draft.copy(timer = timerDraft(set.timers, set.timers.size))) }) {
                Text("add timer", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Ink.Secondary)
            }
        }
        Spacer(Modifier.height(28.dp))
        LineRow {
            RowLabel("repeat", "how often the timers run")
            Step("−", set.repeat > 1) { change(set.copy(repeat = set.repeat - 1)) }
            Text("${set.repeat} x", fontSize = 20.sp)
            Step("+", set.repeat < MOST_REPEATS) { change(set.copy(repeat = set.repeat + 1)) }
        }
    }
}

@Composable
private fun TimerEditor(draft: Draft, timer: TimerDraft, onChange: (Draft) -> Unit) {
    val timers = draft.preset.set.timers
    val new = timer.index >= timers.size
    val seconds = parseTime(timer.minutes, timer.seconds)
    var leaving by remember(timer) { mutableStateOf(false) }
    val changed = timer != timerDraft(timers, timer.index)
    fun edit(t: TimerDraft) = onChange(draft.copy(timer = t))
    fun close(timers: List<WatchTimer>) = onChange(draft.copy(preset = draft.preset.copy(set = draft.preset.set.copy(timers = timers)), timer = null))

    ModuleScaffold((if (draft.saved == null) "timer › new preset › " else "timer › preset › ") + if (new) "new timer" else "timer ${timer.index + 1}", onBack = { if (changed && !leaving) leaving = true else close(timers) }, besideBack = {
        if (leaving) {
            LeavingMessage { leaving = false }
        } else {
            WordsThen {
                BottomWord("done", if (seconds == null) Tone.Dim else Tone.Primary, enabled = seconds != null) {
                    if (seconds != null) {
                        val t = WatchTimer(timer.name.trim(), seconds)
                        close(if (new) timers + t else timers.mapIndexed { i, old -> if (i == timer.index) t else old })
                    }
                }
                if (!new) BottomWord("remove", Tone.Secondary) { close(timers.filterIndexed { i, _ -> i != timer.index }) }
            }
        }
    }) {
        LineField(timer.name, "name", 28) { edit(timer.copy(name = shortName(it, TIMER_NAME))) }
        val shown = TimerSet(List(timer.index) { WatchTimer("", 0) } + WatchTimer(timer.name, 0)).asSent().timers.last().name
        Hint(if (cleanTimerName(timer.name) == timer.name && timer.name.isNotEmpty()) "" else "$shown on the watch")
        Spacer(Modifier.height(20.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            fun paste(m: String, s: String) = edit(timer.copy(minutes = m, seconds = s))
            NumberField(timer.minutes, "min", ImeAction.Next, onTime = ::paste) { edit(timer.copy(minutes = it)) }
            Spacer(Modifier.width(20.dp))
            NumberField(timer.seconds, "sec", ImeAction.Done, onTime = ::paste) { edit(timer.copy(seconds = it)) }
        }
        val typed = timer.minutes.isNotEmpty() || timer.seconds.isNotEmpty()
        Hint(if (seconds == null && typed) "from 0:01 to 60:00" else "")
    }
}

/** `−` or `+`; the [last] one ends where the switches of other rows do. */
@Composable
private fun Step(label: String, enabled: Boolean, last: Boolean = label == "+", onClick: () -> Unit) {
    Text(
        label, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = if (enabled) Ink.Primary else Ink.Dim,
        modifier = Modifier.clickableNoRipple { if (enabled) onClick() }.padding(start = 18.dp, end = if (last) 0.dp else 18.dp),
    )
}

/** Up to two digits. A whole time pasted into it, such as `3:00`, goes to [onTime]; anything else that is typed or pasted is dropped. */
@Composable
fun NumberField(
    value: String, label: String, action: ImeAction, modifier: Modifier = Modifier, onTime: (String, String) -> Unit, onChange: (String) -> Unit,
) {
    Column(Modifier.width(96.dp)) {
        LineField(value, "0", 44, KeyboardType.Number, action, modifier) { text ->
            val time = pastedTime(text)
            if (time != null) onTime(time.first, time.second) else onChange(twoDigits(text))
        }
        Hint(label)
    }
}

/** Something to type, on a line. Numbers are light, as everywhere, and typing replaces the one that was there. */
@Composable
fun LineField(
    value: String,
    hint: String,
    size: Int,
    type: KeyboardType = KeyboardType.Text,
    action: ImeAction = ImeAction.Next,
    modifier: Modifier = Modifier,
    onChange: (String) -> Unit,
) {
    val number = type == KeyboardType.Number
    val weight = if (number) FontWeight.Light else FontWeight.Bold
    var typed by remember { mutableStateOf(TextFieldValue(value)) }
    var focused by remember { mutableStateOf(false) }
    val shown = when {
        // Marked before it is entered: a digit that comes right then must not be added to the old ones.
        number && !focused -> TextFieldValue(value, TextRange(0, value.length))
        typed.text == value -> typed
        else -> TextFieldValue(value, TextRange(value.length))
    }
    val now by rememberUpdatedState(value)
    var found by remember { mutableStateOf("") } // when it was entered
    fun markAll() {
        found = now
        typed = TextFieldValue(now, TextRange(0, now.length))
    }
    LaunchedEffect(focused) {
        if (focused && number) {
            withFrameNanos { } // the tap that brought it here puts the cursor somewhere
            if (now == found) markAll()
        }
    }
    val marked = LocalTextSelectionColors.current
    CompositionLocalProvider(LocalTextSelectionColors provides if (focused) marked else TextSelectionColors(marked.handleColor, Color.Transparent)) { BasicTextField(
        value = shown,
        onValueChange = {
            typed = it
            if (it.text != value) onChange(it.text)
        },
        singleLine = true,
        textStyle = TextStyle(fontFamily = Urbanist, fontSize = size.sp, fontWeight = weight, color = Ink.Primary),
        cursorBrush = SolidColor(Ink.Primary),
        keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = action),
        decorationBox = { field ->
            Column {
                Box {
                    if (value.isEmpty()) Text(hint, fontSize = size.sp, fontWeight = weight, color = Ink.Dim)
                    field()
                }
                Spacer(Modifier.height(4.dp))
                HorizontalDivider(color = Ink.Dim)
            }
        },
        modifier = modifier.fillMaxWidth().onFocusChanged {
            if (it.isFocused && !focused && number) markAll()
            focused = it.isFocused
        },
    ) }
}
