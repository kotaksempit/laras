package com.kotaksempit.laras.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.protocol.TimerSet
import com.kotaksempit.laras.protocol.WatchTimer
import kotlinx.coroutines.delay

/** For a watch with one timer: only its length can be set. */
@Composable
fun PlainTimerScreen(state: WatchUiState, onBack: () -> Unit) {
    val runner = Watch.runner(state.id)
    val sending by runner.sendingTimers.collectAsState()
    WhenConnected(state) { runner.readTimers() }
    var asked by remember { mutableStateOf<TimerSet?>(null) }
    LaunchedEffect(state.pending.timers) { state.pending.timers?.let { asked = it } }
    val there = asked != null && state.pending.timers == null && state.snapshot.timers == asked
    LaunchedEffect(there) {
        if (there) {
            delay(MESSAGE_MS)
            asked = null
        }
    }
    fun text(set: TimerSet) = timeText(set.totalSeconds / 60)
    val message = timerMessage(state.pending.timers?.let(::text), state.connected, sending > 0, asked?.takeIf { there }?.let(::text)) ?: awayMessage(state)

    ModuleScaffold("timer", onBack, besideBack = { Messages { message?.let { MessageLine(it) } } }) {
        BigName(state.snapshot.timers?.let(::text) ?: "not read yet")
        Hint("on the watch")
        Spacer(Modifier.height(22.dp))
        PickedRow("length", PLAIN_TIMER.hint, (state.pending.timers ?: state.snapshot.timers)?.let { it.totalSeconds / 60 }, PLAIN_TIMER) { minutes ->
            Watch.act { runner.sendTimers(TimerSet(listOf(WatchTimer("", minutes * 60)))) }
        }
    }
}
