package com.kotaksempit.laras.ui

import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.Alignment
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.protocol.Alarm
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/** One alarm fills the page (MTG-B4000); several are listed one per row (GBX-100). */
@Composable
fun AlarmScreen(state: WatchUiState, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val alarms = state.snapshot.alarms.take(state.model.alarms).map { it.toAlarm() }
    val busy by Watch.runner(state.id).watchBusy.collectAsState()
    var editing by remember { mutableStateOf<Int?>(null) }
    var saving by remember { mutableIntStateOf(0) }
    val seenAt = state.snapshot.alarmsAtMs ?: state.snapshot.lastSyncEpochMs

    fun save(index: Int, change: (Alarm) -> Alarm) = scope.launch {
        saving++
        Watch.runner(state.id).setAlarm(index, change)
        saving--
    }
    val waiting = saving > 0 || state.pending.alarms != null
    val stored = settingMessage(waiting, state.connected, notKept = false, known = true, busy, state.model, askedJustNow(waiting))
    val h24 = state.h24()
    // Something may have been changed on the watch since.
    val message = stored ?: seenAt?.takeIf { alarms.isNotEmpty() }?.let { Message("as on the watch at ${timeText(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()), h24)}") }
        ?: if (state.connected) null else Message(notConnectedHint(state.model))

    editing?.let { index ->
        val alarm = alarms.getOrNull(index) ?: return@let
        val title = "${alarmMenuLabel(state.model)} › " + if (alarms.size == 1) "time" else "alarm ${index + 1}"
        return AlarmEditor(title, alarm, h24, onBack = { editing = null }) { h, m ->
            save(index) { it.copy(hour = h, minute = m, enabled = true) }
            editing = null
        }
    }

    ModuleScaffold(alarmMenuLabel(state.model), onBack, besideBack = {
        Messages {
            message?.let { MessageLine(it) }
            if (stored == null && alarms.size > 1) Hint("snooze rings again every 5 minutes, up to 7 times", Ink.Dim)
        }
    }) {
        if (alarms.isEmpty()) {
            Hint("connect the watch once to read the ${alarmMenuLabel(state.model)}")
            return@ModuleScaffold
        }
        if (alarms.size == 1) {
            SingleAlarm(alarms[0], h24, onEdit = { editing = 0 }) { on -> save(0) { it.copy(enabled = on) } }
        } else {
            alarms.forEachIndexed { i, alarm ->
                AlarmRow(alarm, h24, onEdit = { editing = i }, onSnooze = { save(i) { it.copy(snooze = alarm.snooze != true) } }) { on -> save(i) { it.copy(enabled = on) } }
            }
        }
    }
}

private fun alarmText(alarm: Alarm, h24: Boolean) = alarmTime(alarm.hour, alarm.minute, h24).let { (time, half) -> withHalf(time, half) }

@Composable
private fun SingleAlarm(alarm: Alarm, h24: Boolean, onEdit: () -> Unit, onToggle: (Boolean) -> Unit) {
    BigNumber(alarmText(alarm, h24), Modifier.clickableNoRipple(onEdit), if (alarm.enabled) Ink.Primary else Ink.Dim)
    Spacer(Modifier.height(6.dp))
    Text(
        if (alarm.oneTime) "once" else "daily",
        color = Ink.Secondary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
    )
    Spacer(Modifier.height(22.dp))
    LineRow {
        Text(
            if (alarm.enabled) "on" else "off",
            fontSize = 20.sp, fontWeight = FontWeight.Bold,
            color = if (alarm.enabled) Ink.Primary else Ink.Secondary,
            modifier = Modifier.weight(1f),
        )
        PillSwitch(alarm.enabled, onToggle)
    }
}

@Composable
private fun AlarmRow(alarm: Alarm, h24: Boolean, onEdit: () -> Unit, onSnooze: () -> Unit, onToggle: (Boolean) -> Unit) {
    LineRow {
        Text(
            alarmText(alarm, h24),
            fontSize = 28.sp, fontWeight = FontWeight.Light,
            color = if (alarm.enabled) Ink.Primary else Ink.Dim,
            modifier = Modifier.weight(1f).clickableNoRipple(onEdit),
        )
        Text(
            if (alarm.snooze == true) "snooze on" else "snooze off",
            fontSize = 16.sp,
            color = if (alarm.enabled && alarm.snooze == true) Ink.Primary else Ink.Dim,
            modifier = Modifier.clickableNoRipple(onSnooze).padding(horizontal = 14.dp, vertical = 8.dp),
        )
        PillSwitch(alarm.enabled, onToggle)
    }
}

@Composable
private fun AlarmEditor(title: String, alarm: Alarm, h24: Boolean, onBack: () -> Unit, onSave: (Int, Int) -> Unit) {
    val (time, half) = alarmTime(alarm.hour, alarm.minute, h24)
    var hour by rememberSaveable { mutableStateOf(time.substringBefore(':')) }
    var minute by rememberSaveable { mutableStateOf(time.substringAfter(':')) }
    var pm by rememberSaveable { mutableStateOf(half == "pm") }
    val typed = parseAlarm(hour, minute, pm.takeIf { !h24 })
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocus() }

    fun paste(h: String, m: String) {
        hour = h
        minute = m
    }

    ModuleScaffold(title, onBack, besideBack = {
        val wrong = typed == null && hour.isNotEmpty() && minute.isNotEmpty()
        val message = if (wrong) Message(if (h24) "from 00:00 to 23:59" else "from 1:00 to 12:59") else null
        WordAndMessage("save", message, if (typed == null) Tone.Dim else Tone.Primary, enabled = typed != null) {
            if (typed != null) onSave(typed.first, typed.second)
        }
    }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NumberField(hour, "hour", ImeAction.Next, Modifier.focusRequester(first), ::paste) { hour = it }
            Spacer(Modifier.width(20.dp))
            NumberField(minute, "min", ImeAction.Done, onTime = ::paste) { minute = it }
            if (!h24) {
                Spacer(Modifier.width(28.dp))
                Options(listOf("am", "pm"), if (pm) 1 else 0) { pm = it == 1 }
            }
        }
    }
}
