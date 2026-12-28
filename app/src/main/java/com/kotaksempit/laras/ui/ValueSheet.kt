package com.kotaksempit.laras.ui

import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import kotlin.math.abs
import kotlinx.coroutines.launch

/** Behind what slides up from below. */
internal val PANEL = Color(0xFF121214)
private const val NUMBER = 44
private const val ROW = 56 // sp, as it holds a number
private const val DIGITS = 6
private const val LOW_SCREEN = 560

/** A row with a [value] that is set in a panel. Null: not known yet. */
@Composable
fun PickedRow(label: String, note: String, value: Int?, input: ValueInput, onSet: (Int) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    LineRow(onClick = { open = true }.takeIf { value != null }) {
        RowLabel(label, note)
        PickedValue(value, input)
    }
    if (open && value != null) ValueSheet(label, note, value, input, onSet) { open = false }
}

@Composable
fun PickedValue(value: Int?, input: ValueInput) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(value?.let(input.text) ?: "–", fontSize = 20.sp, color = if (value == null) Ink.Dim else Ink.Primary)
    if (value != null) OpensPage()
}

/** Slides up to set a value, which was [now]: swiped, or typed after a tap on a number. Nothing happens to it before `set`. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ValueSheet(title: String, note: String, now: Int, input: ValueInput, onSet: (Int) -> Unit, onClose: () -> Unit) {
    val before = rememberSaveable { now } // the watch may tell another one meanwhile
    val wheels = remember(before) { input.wheels(before) }
    var picked by rememberSaveable { mutableStateOf(ArrayList(input.picked(before))) }
    var texts by rememberSaveable { mutableStateOf<ArrayList<String>?>(null) } // while typing
    var first by rememberSaveable { mutableStateOf(0) }
    val value = (texts?.let { input.typed(it, before) } ?: picked.takeIf { texts == null })?.let { input.value(it, before) }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val leave = { scope.launch { sheet.hide() }.invokeOnCompletion { onClose() }.let {} }

    ModalBottomSheet(onDismissRequest = onClose, sheetState = sheet, containerColor = PANEL, contentColor = Ink.Primary, scrimColor = Color.Black.copy(alpha = 0.7f), dragHandle = null) {
        Column(Modifier.fillMaxWidth().imePadding().padding(start = 22.dp, end = 22.dp, top = 24.dp, bottom = 16.dp)) {
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            if (value == null) Hint(input.hint, Ink.Primary) else Hint(note)
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                val typing = texts
                val focus = remember { FocusRequester() }
                wheels.forEachIndexed { i, w ->
                    if (typing == null) {
                        WheelOf(w, picked[i], onPick = { n ->
                            picked = ArrayList(input.swiped(ArrayList(picked).also { it[i] = n }, before))
                            picked[i]
                        }) {
                            if (w.typed) {
                                first = i
                                texts = ArrayList(wheels.zip(picked) { wheel, n -> if (wheel.typed) wheel.text(n).filter(Char::isDigit) else "$n" })
                            }
                        }
                    } else {
                        Box(Modifier.width(if (wheels.size == 1) 180.dp else 88.dp).padding(vertical = 14.dp)) {
                            LineField(
                                typing[i], "0", NUMBER, KeyboardType.Number, if (i == wheels.lastIndex) ImeAction.Done else ImeAction.Next,
                                if (i == first) Modifier.focusRequester(focus) else Modifier,
                            ) { text -> texts = ArrayList(typing).also { it[i] = text.filter { c -> c in '0'..'9' }.take(DIGITS) } }
                        }
                    }
                    Text(
                        w.unit, color = if (w.unit == ".") Ink.Primary else Ink.Secondary, fontWeight = if (w.unit == ".") FontWeight.Light else FontWeight.Normal,
                        fontSize = if (w.unit == ".") NUMBER.sp else 18.sp, modifier = Modifier.padding(start = 6.dp, end = if (i == wheels.lastIndex) 0.dp else 14.dp),
                    )
                }
                LaunchedEffect(typing != null) { if (typing != null) focus.requestFocus() }
            }
            Row(Modifier.fillMaxWidth().padding(top = 14.dp)) {
                BottomWord("set", if (value != null) Tone.Primary else Tone.Dim, enabled = value != null) {
                    if (value != null) {
                        if (value != before) onSet(value)
                        leave()
                    }
                }
                Spacer(Modifier.weight(1f))
                Box(Modifier.alignByBaseline()) { TextAction("cancel", Tone.Dim, onClick = leave) }
            }
        }
    }
}

/** Swiping past the end of a wheel must not move the panel. */
private val KEEP = object : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = available
    override suspend fun onPostFling(consumed: Velocity, available: Velocity) = available
}

/**
 * The numbers of [wheel] with the one in the middle picked. A tap on another brings it there, a tap on the picked one is for [onTap].
 * [onPick] returns the number to stand at instead, if the one it is given cannot be.
 */
@Composable
private fun WheelOf(wheel: Wheel, at: Int, onPick: (Int) -> Int, onTap: () -> Unit) {
    val around = if (LocalConfiguration.current.screenHeightDp < LOW_SCREEN) 1 else 2
    val row = with(LocalDensity.current) { ROW.sp.toDp() }
    val rowPx = with(LocalDensity.current) { ROW.sp.toPx() }
    val list = rememberLazyListState(wheel.values.indexOf(at).coerceAtLeast(0))
    val scope = rememberCoroutineScope()
    val middle by remember { derivedStateOf { (list.firstVisibleItemIndex + if (list.firstVisibleItemScrollOffset > rowPx / 2) 1 else 0).coerceIn(wheel.values.indices) } }
    LaunchedEffect(middle) { onPick(wheel.values[middle]) }
    val wanted by rememberUpdatedState(at)
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress to wanted }.collect { (moving, _) ->
            if (moving) return@collect
            val stand = wheel.values.indexOf(onPick(wheel.values[middle]))
            if (stand >= 0 && stand != middle) list.animateScrollToItem(stand)
        }
    }
    val widest = remember(wheel) { wheel.values.map(wheel.text).maxBy { it.length } }
    Box(Modifier.height(row * (2 * around + 1)), contentAlignment = Alignment.Center) {
        Text(widest, fontSize = NUMBER.sp, fontWeight = FontWeight.Light, maxLines = 1, softWrap = false, modifier = Modifier.alpha(0f).padding(horizontal = 8.dp).clearAndSetSemantics {})
        LazyColumn(
            Modifier.matchParentSize().nestedScroll(KEEP).semantics { stateDescription = "${wheel.text(wheel.values[middle])} ${wheel.unit}" },
            state = list, flingBehavior = rememberSnapFlingBehavior(list), contentPadding = PaddingValues(vertical = row * around),
        ) {
            itemsIndexed(wheel.values) { i, n ->
                Box(
                    Modifier.fillMaxWidth().height(row).clickableNoRipple { if (i == middle) onTap() else scope.launch { list.animateScrollToItem(i) } }
                        .graphicsLayer {
                            val away = abs(i - list.firstVisibleItemIndex - list.firstVisibleItemScrollOffset / rowPx)
                            val size = if (away < 1) lerp(1f, 0.62f, away) else lerp(0.62f, 0.42f, (away - 1).coerceAtMost(1f))
                            scaleX = size
                            scaleY = size
                            alpha = if (away < 1) lerp(1f, 0.45f, away) else lerp(0.45f, 0.2f, (away - 1).coerceAtMost(1f))
                        },
                    contentAlignment = Alignment.Center,
                ) { Text(wheel.text(n), fontSize = NUMBER.sp, fontWeight = FontWeight.Light, maxLines = 1, softWrap = false) }
            }
        }
    }
}
