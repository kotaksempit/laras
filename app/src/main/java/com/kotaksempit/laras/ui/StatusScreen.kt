package com.kotaksempit.laras.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.data.ChargeDay
import com.kotaksempit.laras.data.Finding
import com.kotaksempit.laras.data.StatusData
import com.kotaksempit.laras.data.chargeDays
import com.kotaksempit.laras.data.charging
import com.kotaksempit.laras.data.checkDays
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private const val GRAPH_DAYS = 14

/** How the watch is doing: light, time corrections and the self check. */
@Composable
fun StatusScreen(state: WatchUiState, onBack: () -> Unit) {
    val stored = remember(state.id) { Watch.statusData(state.id) }
    val loaded by stored.collectAsState(initial = null)
    var today by remember { mutableStateOf(LocalDate.now()) }
    var zone by remember { mutableStateOf(ZoneId.systemDefault()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                today = LocalDate.now()
                zone = ZoneId.systemDefault()
                delay(60_000)
            }
        }
    }
    val data = loaded ?: return
    var check by rememberSaveable { mutableStateOf(false) }
    if (check) return SelfCheckPage(state, data, today, zone) { check = false }

    val enough = state.model.enoughLight ?: return
    val h24 = state.h24()
    ModuleScaffold("status", onBack, besideBack = { awayMessage(state)?.let { Messages { MessageLine(it) } } ?: WordsThen {} }) {
        val now = remember(data, today, zone) { charging(data, today, zone) }
        Headline(chargingTitle(now, enough))
        Hint(chargingNote(now, read = data.readAtMs != null))
        PowerGraph(remember(data, today, zone) { chargeDays(data, today, zone, GRAPH_DAYS) }, enough)
        val synced = state.snapshot.lastSyncEpochMs?.let { whenText(Instant.ofEpochMilli(it).atZone(zone), today, h24) }
        FactRow("bluetooth", "last time correction", synced)
        val radio = radioText(data, today, zone, h24)
        FactRow("radio signal", radio?.second ?: "last time correction", radio?.first)
        val last = data.checks.lastOrNull()
        val note = last?.let { whenText(Instant.ofEpochMilli(it.atMs).atZone(zone), today, h24) } ?: tooEarlyNote(checkDays(data, today, zone))
        ValueRow("self check", last?.let(::checkShort) ?: "too early", note) { check = true }
    }
}

/** What a page has to say, in words. */
@Composable
private fun Headline(text: String) = Text(
    text, fontWeight = FontWeight.Bold, lineHeight = 1.1.em, maxLines = 1, softWrap = false,
    autoSize = TextAutoSize.StepBased(minFontSize = 20.sp, maxFontSize = 40.sp, stepSize = 1.sp),
)

@Composable
private fun FactRow(label: String, note: String, value: String?) = LineRow {
    RowLabel(label, note)
    Spacer(Modifier.width(14.dp))
    Value(value ?: "none yet", if (value == null) Ink.Secondary else Ink.Primary)
}

/** A bar for each day, today's in white, and the line which it should be above. A day of which nothing is known has only a dark stub. */
@Composable
private fun PowerGraph(days: List<ChargeDay>, enough: Double) {
    val good = days.count { d -> d.power?.let { it >= enough } == true }
    Spacer(Modifier.height(18.dp))
    Canvas(Modifier.fillMaxWidth().height(120.dp).semantics { contentDescription = "light per day, enough on $good of the last ${days.size} days" }) {
        val slot = size.width / days.size
        val stub = 2.dp.toPx()
        days.forEachIndexed { i, day ->
            val color = if (day.power == null) Ink.Divider else if (i == days.lastIndex) Ink.Primary else Ink.Secondary
            bar(color, i, slot, (size.height * powerHeight(day.power ?: 0.0)).coerceAtLeast(stub))
        }
        val y = size.height * (1 - powerHeight(enough))
        drawLine(Ink.Live, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.5.dp.toPx())
    }
    Spacer(Modifier.height(4.dp))
    Row(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
        days.forEachIndexed { i, day ->
            val now = i == days.lastIndex
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    if (now) "today" else "${day.date.dayOfMonth}", fontSize = 10.sp, maxLines = 1, softWrap = false,
                    color = if (now) Ink.Primary else Ink.Muted, modifier = Modifier.wrapContentWidth(unbounded = true),
                )
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = Ink.Live)) { append("green line") }
            append(" · enough light to keep its charge")
        },
        color = Ink.Muted, fontSize = 12.sp, lineHeight = 1.5.em,
    )
    Spacer(Modifier.height(16.dp))
}

private val CHECKING = Message("checking…", Sign.Going)

@Composable
private fun SelfCheckPage(state: WatchUiState, data: StatusData, today: LocalDate, zone: ZoneId, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var outcome by remember { mutableStateOf<Message?>(null) }
    LaunchedEffect(outcome) {
        if (outcome != null && outcome != CHECKING) {
            delay(MESSAGE_MS)
            outcome = null
        }
    }
    val h24 = state.h24()
    ModuleScaffold("status › self check", onBack, besideBack = {
        WordAndMessage("check now", outcome ?: awayMessage(state), Tone.Primary) {
            outcome = CHECKING
            scope.launch {
                outcome = if (Watch.runner(state.id).checkNow()) Message("checked", Sign.Done) else Message("the watch did not answer", Sign.Failed)
            }
        }
    }) {
        val last = data.checks.lastOrNull()
        if (last == null) {
            Headline("too early")
            Hint(tooEarlyNote(checkDays(data, today, zone)))
            Spacer(Modifier.height(10.dp))
            Hint("the watch notes its battery, light and hands all day. after 30 days that is enough to tell whether something is wrong.")
            return@ModuleScaffold
        }
        fun at(ms: Long) = whenText(Instant.ofEpochMilli(ms).atZone(zone), today, h24)
        Headline(checkTitle(last))
        Hint("${at(last.atMs)} · from the last 30 days")
        Spacer(Modifier.height(18.dp))
        PartRow("battery", batteryNote(last.battery), last.battery)
        PartRow("solar cell", solarNote(last.solar), last.solar)
        PartRow("hands", handsNote(last.hands), last.hands)
        val earlier = data.checks.dropLast(1).asReversed()
        if (earlier.isEmpty()) return@ModuleScaffold
        Spacer(Modifier.height(16.dp))
        Hint("earlier checks")
        Spacer(Modifier.height(8.dp))
        earlier.forEach { c ->
            LineRow {
                Text(checkLine(c), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(at(c.atMs), fontSize = 16.sp, color = Ink.Secondary)
            }
        }
    }
}

@Composable
private fun PartRow(label: String, note: String, found: Finding) = LineRow {
    RowLabel(label, note)
    Spacer(Modifier.width(14.dp))
    Value(findingWord(found), Ink.Primary)
}
