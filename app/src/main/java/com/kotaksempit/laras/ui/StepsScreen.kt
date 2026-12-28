package com.kotaksempit.laras.ui

import java.time.LocalTime
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.data.DaySteps
import com.kotaksempit.laras.data.StepData
import com.kotaksempit.laras.data.stepDays
import com.kotaksempit.laras.protocol.Setting
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private const val NO_DAY = Long.MIN_VALUE

@Composable
fun StepsScreen(state: WatchUiState, onBack: () -> Unit) {
    val steps = remember(state.id) { Watch.stepData(state.id) }
    val loaded by steps.collectAsState(initial = null)
    var today by remember { mutableStateOf(LocalDate.now()) }
    var zone by remember { mutableStateOf(ZoneId.systemDefault()) }
    var hour by remember { mutableIntStateOf(LocalTime.now().hour) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            Watch.readSteps()
            while (true) { // the day can end, or the phone travel, while this is open
                today = LocalDate.now()
                zone = ZoneId.systemDefault()
                hour = LocalTime.now().hour
                delay(60_000)
            }
        }
    }
    WhenConnected(state) { readUntilTold(state, GOAL) }
    val data = loaded ?: return
    val days = remember(data, today, zone) { stepDays(data, today, zone) }

    var chosen by rememberSaveable { mutableLongStateOf(NO_DAY) }
    val past = days.drop(1).find { it.date.toEpochDay() == chosen }
    if (past != null) {
        var deleting by remember(past.date) { mutableStateOf(false) }
        ModuleScaffold("steps › day", onBack = { if (deleting) deleting = false else chosen = NO_DAY }, besideBack = {
            if (deleting) {
                // The watch sends its hours only once.
                val sent = data.sent.keys.any { Instant.ofEpochSecond(it * 3600).atZone(zone).toLocalDate() == past.date }
                DeleteQuestion(if (sent) "health connect keeps its copy" else "there is no other copy") {
                    chosen = NO_DAY
                    Watch.act { Watch.deleteSteps(state.id, past.date, zone) }
                }
            } else {
                WordsThen { BottomWord("delete", Tone.Secondary) { deleting = true } }
            }
        }) {
            Total(past.total, dayLabel(past.date, today))
            Hours(past, now = null, h24 = state.h24())
        }
        return
    }
    ModuleScaffold("steps", onBack, scroll = false, besideBack = if (!state.model.hasProfile) null else ({ SettingsNote(state, GOAL, if (state.connected) "" else notConnectedHint(state.model)) })) {
        Today(state, data, days, zone, hour) { chosen = it.toEpochDay() }
    }
}

@Composable
private fun ColumnScope.Today(state: WatchUiState, data: StepData, days: List<DaySteps>, zone: ZoneId, hour: Int, onPick: (LocalDate) -> Unit) {
    val day = days.first()
    val readAt = data.readAtMs
    if (readAt == null) {
        Text("no steps yet", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink.Secondary)
    } else {
        Total(day.total, "${goalLine(state.setting(Setting.STEP_GOAL))}today · ${updatedLine(readAt, day.date, zone, state.h24())}")
    }
    if (readAt != null) Hours(day, now = hour, h24 = state.h24())
    Spacer(Modifier.height(20.dp))
    val list = rememberLazyListState()
    LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().fadesBelow(list.canScrollForward), state = list) {
        items(days.drop(1)) { d ->
            LineRow(onClick = { onPick(d.date) }) {
                Text(dayLabel(d.date, day.date), fontSize = 16.sp, color = Ink.Secondary, modifier = Modifier.weight(1f))
                Text(groupDigits(d.total), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    if (state.model.hasProfile) GoalRow(state)
}

@Composable
private fun Total(steps: Int, line: String) {
    BigNumber(groupDigits(steps))
    Hint(line)
}

/** Steps per hour, that of [now] in white, and how many of the day's steps are not in it. [now] is null for another day than today. */
@Composable
private fun Hours(day: DaySteps, now: Int?, h24: Boolean) {
    val most = day.hours.max()
    val spoken = if (most == 0) "no hourly steps" else "steps per hour, most at ${hourText(day.hours.indexOf(most), h24)}"
    Spacer(Modifier.height(20.dp))
    Canvas(Modifier.fillMaxWidth().height(72.dp).semantics { contentDescription = spoken }) {
        val slot = size.width / 24
        val stub = 2.dp.toPx()
        day.hours.forEachIndexed { hour, n ->
            val high = if (n == 0) stub else (size.height * n / most).coerceAtLeast(stub)
            bar(if (n == 0) Ink.Divider else if (hour == now) Ink.Primary else Ink.Secondary, hour, slot, high)
        }
    }
    Spacer(Modifier.height(4.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        dayHours(h24).forEach { Text(it, fontSize = 10.sp, color = Ink.Muted) }
    }
    if (day.unplaced > 0) {
        Spacer(Modifier.height(6.dp))
        Hint("${groupDigits(day.unplaced)} without hourly detail${if (now != null) " yet" else ""}")
    }
}
