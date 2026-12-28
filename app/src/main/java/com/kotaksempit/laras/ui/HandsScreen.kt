package com.kotaksempit.laras.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.protocol.Hand
import com.kotaksempit.laras.sync.HandStep
import kotlinx.coroutines.channels.Channel
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.cos
import kotlin.math.sin

/** Which hand is off its place. */
@Composable
fun HandsScreen(state: WatchUiState, onBack: () -> Unit) {
    var open by rememberSaveable { mutableStateOf<Hand?>(null) }
    val day = LocalDate.now(mainClock(Watch.tables, state.snapshot, ZoneId.systemDefault())).dayOfMonth
    open?.let { return HandPage(state, it, day) { open = null } }
    ModuleScaffold("settings › ${state.name} › hands", onBack, besideBack = {
        handMessage(null, state.connected, state.model)?.let { Messages { MessageLine(it) } } ?: WordsThen {}
    }) {
        WatchDial(null, day)
        state.model.hands.forEach { hand -> PageRow(handTitle(hand), handNote(hand)) { open = hand } }
    }
}

/** The watch turns [hand] to where it should point as long as this page is open. The owner looks at the watch and moves it from here. */
@Composable
private fun HandPage(state: WatchUiState, hand: Hand, day: Int, onBack: () -> Unit) {
    var step by rememberSaveable { mutableStateOf<HandStep?>(null) }
    var round by rememberSaveable { mutableIntStateOf(0) }
    var movable by remember { mutableStateOf(false) }
    val moves = remember { Channel<Int>(Channel.UNLIMITED) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, state.connected, round) {
        movable = false
        if (!state.connected) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (step == HandStep.Found || step == HandStep.NotFound) return@repeatOnLifecycle // e.g. the phone was unfolded
            while (moves.tryReceive().isSuccess) { /* tapped before */ }
            Watch.runner(state.id).adjust(hand, moves) {
                step = it
                movable = it == HandStep.Ready || it == HandStep.Moving && movable
            }
        }
    }
    val view = LocalView.current // the owner looks at the watch meanwhile
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    val over = step == HandStep.Found || step == HandStep.NotFound
    ModuleScaffold("settings › ${state.name} › ${handTitle(hand)}", onBack, besideBack = {
        val message = handMessage(step, state.connected, state.model)
        if (hand == Hand.Home && message == null && over) {
            WordsThen {
                BottomWord("check again", Tone.Secondary) {
                    step = null
                    round++
                }
            }
        } else if (hand == Hand.Home) {
            message?.let { Messages { MessageLine(it) } } ?: WordsThen {}
        } else {
            WordAndMessage("done", message, Tone.Primary, onClick = onBack)
        }
    }) {
        if (hand == Hand.Home) WatchDial(hand, day) else CloseUp(hand, day)
        Text(handHeadline(hand, step, day), fontSize = 22.sp, lineHeight = 1.2.em, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Hint(handHint(hand, step))
        if (hand != Hand.Home) MoveButtons(hand, enabled = movable && state.connected) { moves.trySend(it) }
    }
}

@Composable
private fun MoveButtons(hand: Hand, enabled: Boolean, onMove: (Int) -> Unit) {
    Spacer(Modifier.height(20.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        handMoves(hand).forEach { m ->
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, Ink.FillEnd, RoundedCornerShape(12.dp))
                    .clickable(enabled, role = Role.Button) { onMove(m.steps) }
                    .padding(vertical = 9.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(m.label, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = if (enabled) Ink.Primary else Ink.Dim)
                Text(m.unit, fontSize = 10.sp, maxLines = 1, softWrap = false, color = if (enabled) Ink.Muted else Ink.Dim)
            }
        }
    }
}

private fun DrawScope.hand(center: Offset, length: Float, degrees: Float, thick: Float, color: Color) {
    val a = Math.toRadians(degrees.toDouble())
    drawLine(color, center, center + Offset((sin(a) * length).toFloat(), (-cos(a) * length).toFloat()), thick, StrokeCap.Round)
}

private fun DrawScope.ring(center: Offset, radius: Float, marks: Int, mark: Float, thick: Float, color: Color) {
    drawCircle(color, radius, center, style = Stroke(thick))
    repeat(marks) { i ->
        val a = Math.toRadians(i * 360.0 / marks)
        fun at(r: Float) = center + Offset((sin(a) * r).toFloat(), (-cos(a) * r).toFloat())
        drawLine(color, at(radius - 2 * thick), at(radius - 2 * thick - mark), thick)
    }
}

private fun DrawScope.window(center: Offset, width: Float, day: Int, texts: TextMeasurer, frame: Color, ink: Color, thick: Float) {
    val size = Size(width, width * 0.72f)
    drawRoundRect(frame, center - Offset(size.width / 2, size.height / 2), size, CornerRadius(width / 12), Stroke(thick))
    val text = texts.measure("$day", TextStyle(color = ink, fontSize = (width * 0.55f).toSp(), fontWeight = FontWeight.Bold))
    drawText(text, topLeft = center - Offset(text.size.width / 2f, text.size.height / 2f))
}

/** The face of the MTG-B4000, with the hands of [only] standing out, or all. */
@Composable
private fun ColumnScope.WatchDial(only: Hand?, day: Int) {
    val texts = rememberTextMeasurer()
    Canvas(Modifier.align(Alignment.CenterHorizontally).size(250.dp).clearAndSetSemantics {}) {
        val u = size.width / 424 // drawn on a square of that many units
        fun at(x: Int, y: Int) = Offset(x * u, y * u)
        fun ink(h: Hand) = if (only == null || only == h) Ink.Primary else Ink.Dim
        fun line(h: Hand) = if (only == h) Ink.Secondary else Ink.Divider
        ring(at(212, 212), 208 * u, 12, 14 * u, 2 * u, Ink.Divider)
        ring(at(149, 275), 72 * u, 0, 0f, 2 * u, line(Hand.Mode))
        ring(at(144, 144), 50 * u, 12, 5 * u, 2 * u, line(Hand.Home))
        ring(at(309, 212), 50 * u, 12, 5 * u, 2 * u, line(Hand.World))
        ring(at(268, 279), 17 * u, 0, 0f, 2 * u, line(Hand.World))
        hand(at(149, 275), 50 * u, 8f, 5 * u, ink(Hand.Mode))
        hand(at(309, 212), 26 * u, 300f, 5 * u, ink(Hand.World))
        hand(at(309, 212), 38 * u, 54f, 4 * u, ink(Hand.World))
        hand(at(268, 279), 11 * u, 150f, 3 * u, ink(Hand.World))
        rotate(45f, at(319, 319)) { window(at(319, 319), 38 * u, day, texts, line(Hand.Date), ink(Hand.Date), 2 * u) }
        hand(at(144, 144), 38 * u, 335f, 4 * u, ink(Hand.Home))
        hand(at(212, 212), 125 * u, 302f, 10 * u, ink(Hand.Home))
        hand(at(212, 212), 185 * u, 51f, 7 * u, ink(Hand.Home))
        drawCircle(Ink.Background, 9 * u, at(212, 212))
        drawCircle(ink(Hand.Home), 9 * u, at(212, 212), style = Stroke(4 * u))
    }
    Spacer(Modifier.height(16.dp))
}

/** How it should look on the watch. */
@Composable
private fun ColumnScope.CloseUp(hand: Hand, day: Int) {
    val texts = rememberTextMeasurer()
    val spoken = if (hand == Hand.Date) "the date window with $day in its middle" else "a dial with its hand${if (hand == Hand.World) "s" else ""} at 12"
    Canvas(Modifier.align(Alignment.CenterHorizontally).size(width = 210.dp, height = if (hand == Hand.Date) 130.dp else 210.dp).clearAndSetSemantics { contentDescription = spoken }) {
        val u = size.width / 240
        if (hand == Hand.Date) {
            window(center, 170 * u, day, texts, Ink.Secondary, Ink.Primary, 3 * u)
            return@Canvas
        }
        ring(center, 112 * u, 60, 5 * u, 1.5f * u, Ink.Divider)
        ring(center, 112 * u, 12, 10 * u, 2 * u, Ink.Dim)
        if (hand == Hand.World) hand(center, 58 * u, 0f, 10 * u, Ink.Primary)
        hand(center, 88 * u, 0f, 6 * u, Ink.Primary)
        drawCircle(Ink.Background, 8 * u, center)
        drawCircle(Ink.Primary, 8 * u, center, style = Stroke(3 * u))
    }
    Spacer(Modifier.height(16.dp))
}
