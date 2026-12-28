package com.kotaksempit.laras.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt

/** Where row [from] of [count] ends up when it is let go [dy] below its place. */
fun dropIndex(from: Int, dy: Float, rowHeight: Int, count: Int): Int =
    if (rowHeight <= 0) from else (from + (dy / rowHeight).roundToInt()).coerceIn(0, count - 1)

/** How many places row [i] steps down to make room while row [from] is held over [to]. */
fun rowsAside(i: Int, from: Int, to: Int): Int = when (i) {
    in from + 1..to -> -1
    in to..<from -> 1
    else -> 0
}

fun <T> List<T>.moved(from: Int, to: Int): List<T> = toMutableList().apply { add(to, removeAt(from)) }

/**
 * Rows of one height that are put in order by their handles. Each [row] gets the modifier for the whole of it and its handle;
 * they keep their places until the finger is lifted.
 */
@Composable
fun ReorderableRows(count: Int, onMove: (from: Int, to: Int) -> Unit, row: @Composable (i: Int, modifier: Modifier, handle: @Composable () -> Unit) -> Unit) {
    var held by remember { mutableStateOf<Int?>(null) }
    var dy by remember { mutableFloatStateOf(0f) }
    var rowHeight by remember { mutableIntStateOf(0) }
    val move by rememberUpdatedState(onMove)
    val from = held
    repeat(count) { i ->
        val aside = if (from == null) 0 else rowsAside(i, from, dropIndex(from, dy, rowHeight, count)) * rowHeight
        val gliding by animateFloatAsState(aside.toFloat(), label = "aside")
        val whole = Modifier
            .onSizeChanged { rowHeight = it.height }
            .zIndex(if (i == from) 1f else 0f)
            // Once let go, the rows are in their new order: nothing is aside any more.
            .graphicsLayer { translationY = if (held == null) 0f else if (i == held) dy else gliding }
            .then(if (i == from) Modifier.background(MaterialTheme.colorScheme.background) else Modifier)
        row(i, whole) {
            if (count > 1) {
                DragHandle(
                    Modifier
                        .pointerInput(i, count) {
                            detectVerticalDragGestures(
                                onDragStart = {
                                    if (held == null) {
                                        dy = 0f
                                        held = i
                                    }
                                },
                                onDragCancel = { if (held == i) held = null },
                                onDragEnd = {
                                    if (held == i) {
                                        val to = dropIndex(i, dy, rowHeight, count)
                                        held = null
                                        if (to != i) move(i, to)
                                    }
                                },
                            ) { change, by ->
                                change.consume()
                                // No further than the list.
                                if (held == i) dy = (dy + by).coerceIn(-i * rowHeight.toFloat(), (count - 1 - i) * rowHeight.toFloat())
                            }
                        }
                        .semantics {
                            contentDescription = "drag to move"
                            customActions = listOfNotNull(
                                CustomAccessibilityAction("move up") { move(i, i - 1); true }.takeIf { i > 0 },
                                CustomAccessibilityAction("move down") { move(i, i + 1); true }.takeIf { i < count - 1 },
                            )
                        },
                )
            }
        }
    }
}

/** Three short lines at the right end of a row; the part to touch is larger, but the row is no higher for it. */
@Composable
private fun DragHandle(modifier: Modifier) = Canvas(
    Modifier.height(20.dp).wrapContentHeight(unbounded = true).then(modifier).size(width = 46.dp, height = 52.dp).padding(start = 30.dp, top = 20.5.dp, bottom = 20.5.dp),
) {
    repeat(3) {
        val y = size.height * it / 2
        drawLine(Ink.Secondary, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
    }
}
