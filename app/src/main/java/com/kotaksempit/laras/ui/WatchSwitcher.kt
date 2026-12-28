package com.kotaksempit.laras.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kotaksempit.laras.AppState
import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.data.WatchId

/** For the selected watch, another one and `add watch`. */
private val LEAST_ROOM = 170.dp

/** The selected watch's name and status, top left. Tapping opens the list of the others in place, as far as the menu, which is [above] the lower edge. With little room it takes the place of the menu: [onCover]. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WatchSwitcher(
    app: AppState,
    state: WatchUiState,
    here: Boolean,
    above: Dp,
    onCover: (Boolean) -> Unit,
    onSelect: (WatchId) -> Unit,
    onAdd: () -> Unit,
    onDebug: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    BackHandler(enabled = open) { open = false }
    LaunchedEffect(here) { if (!here) open = false } // closed again after a swipe
    BoxWithConstraints(Modifier.fillMaxSize().then(if (open) Modifier.clickableNoRipple { open = false } else Modifier)) {
        val room = maxHeight - above > LEAST_ROOM
        LaunchedEffect(open, room) { onCover(open && !room) }
        Column(Modifier.padding(bottom = if (room) above + 14.dp else 0.dp)) {
            Column(Modifier.combinedClickable(onClick = { open = !open }, onLongClick = onDebug)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        state.name, Modifier.weight(1f, fill = false),
                        color = Ink.Strong, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(if (open) " ▴" else " ▾", color = Ink.Strong, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    state.model.battery?.let { scale ->
                        val level = state.snapshot.battery ?: return@let
                        Spacer(Modifier.width(10.dp))
                        Battery(scale.bars(level) ?: return@let, low = scale.isLow(level))
                    }
                    if (state.connected) {
                        Spacer(Modifier.width(10.dp))
                        ConnectedBadge()
                    }
                }
                val auto = if (state.snapshot.autoAdjust == false) " · auto off" else " · auto"
                Hint(syncLine(state, state.h24()).let { if (it.startsWith("synced")) it + auto else it }, syncColor(state))
            }
            if (open) {
                Spacer(Modifier.height(14.dp))
                Column(Modifier.weight(1f, fill = false).scrollsWithFade()) {
                    app.watches.filter { it.id != state.id }.forEach { w ->
                        Column(
                            Modifier
                                .clickableNoRipple {
                                    open = false
                                    onSelect(w.id)
                                }
                                .padding(vertical = 8.dp),
                        ) {
                            Text(w.name, color = Ink.Secondary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                            Hint(syncLine(w, state.h24()).let { if (w.connected) "connected · $it" else it }, syncColor(w))
                        }
                    }
                }
                TextAction("add watch", Tone.Dim, size = 20, onClick = onAdd)
            }
        }
    }
}

private const val BARS = 5

/** As last read: [bars] of five, red when it should be charged soon. */
@Composable
private fun Battery(bars: Int, low: Boolean) = Canvas(Modifier.size(width = 27.dp, height = 12.dp).semantics { contentDescription = "battery $bars of $BARS" }) {
    val line = 1.2.dp.toPx()
    val cap = 2.dp.toPx()
    val body = Size(size.width - cap - line, size.height)
    drawRoundRect(Ink.Secondary, Offset(line / 2, line / 2), Size(body.width - line, body.height - line), CornerRadius(2.5.dp.toPx()), Stroke(line))
    drawRect(Ink.Secondary, Offset(size.width - cap, size.height * 0.3f), Size(cap, size.height * 0.4f))
    val gap = 1.2.dp.toPx()
    val inside = line + gap
    val width = (body.width - 2 * inside - (BARS - 1) * gap) / BARS
    repeat(bars) { i ->
        drawRect(if (low) Ink.Failed else Ink.Strong, Offset(inside + i * (width + gap), inside), Size(width, body.height - 2 * inside))
    }
}
