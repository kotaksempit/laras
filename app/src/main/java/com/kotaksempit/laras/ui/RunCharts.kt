package com.kotaksempit.laras.ui

import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import com.kotaksempit.laras.data.Run

/** Number [i] of a row of bars, each in a [slot] of its own; every graph has the same. It ends at the height [above], if not at its own. */
fun DrawScope.bar(color: Color, i: Int, slot: Float, high: Float, above: Float = high) = drawRoundRect(
    color, topLeft = Offset(slot * (i + 0.15f), size.height - above), size = Size(slot * 0.7f, high), cornerRadius = CornerRadius(1.5.dp.toPx()),
)

/** What was run in a week or month, with a bar for each day. Those of a month climb to the goal at the dashed line; what was run that day is white. */
@Composable
fun RunTotalsView(totals: RunTotals, span: RunSpan, onSpan: (RunSpan) -> Unit) {
    BigNumber(withSmallUnits(totals.big))
    // Not beside the number: a narrow phone has no room for both.
    Row(Modifier.fillMaxWidth()) {
        Box(Modifier.weight(1f).alignByBaseline()) { Hint(totals.line) }
        Box(Modifier.alignByBaseline()) { Options(RunSpan.entries.map { it.title }, span.ordinal) { onSpan(RunSpan.entries[it]) } }
    }
    // As high without a goal, so that nothing moves.
    Box(Modifier.fillMaxWidth().height(24.dp).clearAndSetSemantics {}, contentAlignment = Alignment.BottomEnd) {
        // Only while the line is right below it. With more than the goal it is further down.
        totals.goalText?.takeIf { totals.goal == totals.top }?.let { Text(it, fontSize = 10.sp, color = Ink.Muted) }
    }
    Spacer(Modifier.height(2.dp))
    Canvas(Modifier.fillMaxWidth().height(96.dp).semantics { contentDescription = if (span == RunSpan.Week) "per day" else "the month so far, by day" }) {
        val slot = size.width / totals.bars.size
        val stub = 2.dp.toPx()
        fun high(n: Long) = size.height * n / totals.top
        totals.goal?.let {
            val y = (size.height - high(it)).coerceAtLeast(0.5.dp.toPx())
            drawLine(Ink.Muted, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx())))
        }
        totals.bars.forEachIndexed { i, day ->
            val all = high(day.before + day.own).coerceAtLeast(stub)
            bar(if (day.before + day.own == 0L) Ink.Divider else Ink.Dim, i, slot, all)
            if (day.own > 0) bar(Ink.Primary, i, slot, high(day.own).coerceAtLeast(stub), above = all)
        }
    }
    Spacer(Modifier.height(4.dp))
    Row(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
        totals.labels.forEachIndexed { i, label ->
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                // A day of a month is narrower than its number.
                Text(label, fontSize = 10.sp, maxLines = 1, softWrap = false, color = if (i == totals.now) Ink.Primary else Ink.Muted, modifier = Modifier.wrapContentWidth(unbounded = true))
            }
        }
    }
}

/** `4 h 37 min` with small letters. A distance keeps its own as they are. */
private fun withSmallUnits(text: String): AnnotatedString = buildAnnotatedString {
    if (text.endsWith(" h") || text.endsWith(" min")) {
        text.split(" ").chunked(2).forEachIndexed { i, (n, unit) ->
            append(n)
            withStyle(SpanStyle(fontSize = 0.45.em)) { append(if (i == 0 && text.endsWith(" min") && unit == "h") " $unit " else " $unit") }
        }
    } else {
        append(text)
    }
}

/** How a run went, from its start to its end; nothing if the watch recorded too little. */
@Composable
fun RunGraphView(run: Run, miles: Boolean) {
    val graph = remember(run, miles) { runGraph(run, miles) } ?: return
    val heights = remember(graph) { graph.heights() }
    Spacer(Modifier.height(20.dp))
    Hint(graph.caption)
    Spacer(Modifier.height(8.dp))
    Canvas(Modifier.fillMaxWidth().height(72.dp).semantics { contentDescription = graph.caption }) {
        val thick = 2.dp.toPx()
        fun at(i: Int, h: Float) = Offset(size.width * i / (heights.size - 1), thick + (size.height - 2 * thick) * (1 - h))
        heights.forEachIndexed { i, h ->
            if (h == null) return@forEachIndexed
            val next = heights.getOrNull(i + 1)
            if (next != null) {
                drawLine(Ink.Primary, at(i, h), at(i + 1, next), strokeWidth = thick, cap = StrokeCap.Round)
            } else if (heights.getOrNull(i - 1) == null) {
                drawCircle(Ink.Primary, radius = thick / 2, center = at(i, h)) // alone between two gaps
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    val end = run.samples.maxOf { it.at }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf(0, end / 2, end).forEach { Text(durationText(it), fontSize = 10.sp, color = Ink.Muted) }
    }
}
