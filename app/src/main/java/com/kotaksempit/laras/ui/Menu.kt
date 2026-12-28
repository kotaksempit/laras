package com.kotaksempit.laras.ui

import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import com.kotaksempit.laras.WatchUiState
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

enum class Tone(val color: Color) { Primary(Ink.Primary), Secondary(Ink.Secondary), Dim(Ink.Dim) }

data class MenuItem(val label: String, val onClick: () -> Unit)

/** The bottom-aligned list of big bold words used for navigation. */
@Composable
fun TextMenu(items: List<MenuItem>, modifier: Modifier = Modifier) {
    Column(modifier) {
        items.forEach { item ->
            MenuWord(item.label, Tone.Primary, Modifier.clickable(onClick = item.onClick).padding(vertical = 1.dp))
        }
    }
}

/** A word in the size of the main page's menu. */
@Composable
fun MenuWord(label: String, tone: Tone, modifier: Modifier = Modifier) = Text(
    label,
    color = tone.color,
    fontSize = 30.sp,
    lineHeight = 1.08.em,
    letterSpacing = (-0.01).em,
    fontWeight = FontWeight.Bold,
    modifier = modifier,
)

/** A text action in the menu style, e.g. `sync now`. */
@Composable
fun TextAction(label: String, tone: Tone = Tone.Primary, size: Int = 22, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        label,
        color = if (enabled) tone.color else Ink.Dim,
        fontSize = size.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick).padding(vertical = 4.dp),
    )
}

/** A chevron at the right end of a row that opens a page. */
@Composable
fun OpensPage() = Canvas(Modifier.padding(start = 14.dp, end = 2.dp).size(width = 6.dp, height = 12.dp)) {
    val tip = Offset(size.width, size.height / 2)
    listOf(Offset.Zero, Offset(0f, size.height)).forEach { end ->
        drawLine(Ink.Secondary, end, tip, strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round)
    }
}

/** The one large number or time a page is about. */
@Composable
fun BigNumber(text: String, modifier: Modifier = Modifier) =
    BigNumber(AnnotatedString(text), modifier)

@Composable
fun BigNumber(text: AnnotatedString, modifier: Modifier = Modifier, color: Color = Color.Unspecified) =
    Text(text, color = color, fontSize = 64.sp, fontWeight = FontWeight.Light, lineHeight = 1.em, maxLines = 1, softWrap = false, modifier = modifier)

/** A name in the look of a [BigNumber]; smaller if it is long, so that it stays on one line. */
@Composable
fun BigName(text: String) = Text(
    text, fontWeight = FontWeight.Light, lineHeight = 1.em, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
    autoSize = TextAutoSize.StepBased(minFontSize = 28.sp, maxFontSize = 64.sp, stepSize = 1.sp),
)

/** A time with its `am` or `pm`, if any, small after it. */
fun withHalf(time: String, half: String): AnnotatedString = buildAnnotatedString {
    append(time)
    if (half.isNotEmpty()) withStyle(SpanStyle(fontSize = 0.45.em)) { append(" $half") }
}

/** Small dim explanatory line. */
@Composable
fun Hint(text: String, color: Color = Ink.Muted) {
    Text(text, color = color, fontSize = 12.sp, lineHeight = 1.5.em)
}

/** How something went is to be read easily; anything else is as quiet as `back`. */
fun messageColor(message: Message): Color = if (message.sign == Sign.Done || message.sign == Sign.Failed) Ink.Primary else Ink.Dim

/** Of the [syncLine]. */
fun syncColor(state: WatchUiState): Color =
    if (state.snapshot.needsRepair || state.snapshot.lastResult?.startsWith("failed") == true) Ink.Primary else Ink.Muted

/** A [Message] beside `back`, after its [Sign]. */
@Composable
fun MessageLine(message: Message) = Row {
    val middle = with(LocalDensity.current) { 3.6.sp.roundToPx() } // of the letters, above the line they stand on
    message.sign?.let { SignIcon(it, Modifier.alignBy { icon -> icon.measuredHeight / 2 + middle }.padding(end = 6.dp).size(14.dp)) }
    Box(Modifier.alignByBaseline().widthIn(max = 205.dp)) { Hint(message.text, messageColor(message)) } // two short lines rather than one that reaches `back`
}

/** Messages beside `back`. A few lines are taller than `back`: they stand out evenly, so that it is where it is on every page. */
@Composable
fun RowScope.Messages(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.weight(1f).align(Alignment.CenterVertically).height(30.dp).wrapContentHeight(unbounded = true), content = content)

/** One of the things the page can do, in one row with `back`. */
@Composable
fun RowScope.BottomWord(word: String, tone: Tone, enabled: Boolean = true, onClick: () -> Unit) =
    Box(Modifier.alignByBaseline().padding(end = 18.dp)) { MenuWord(word, tone, Modifier.clickable(enabled = enabled, onClick = onClick)) }

/** What the page can do, as a [word] left of `back`. A [message] takes its place: on a narrow phone there is no room for both. */
@Composable
fun RowScope.WordAndMessage(word: String, message: Message?, tone: Tone = Tone.Dim, enabled: Boolean = true, onClick: () -> Unit) {
    if (message != null) Messages { MessageLine(message) } else WordsThen { BottomWord(word, tone, enabled, onClick) }
}

/** The [words] of a page, with `back` at the right end of the row. */
@Composable
fun RowScope.WordsThen(words: @Composable RowScope.() -> Unit) {
    words()
    Spacer(Modifier.weight(1f))
}

/** In place of the words once `back` was pressed with changes not saved. A tap brings them back, and so does [LEAVING_MS]. */
@Composable
fun RowScope.LeavingMessage(onStay: () -> Unit) {
    val stay by rememberUpdatedState(onStay)
    LaunchedEffect(Unit) {
        delay(LEAVING_MS)
        stay()
    }
    Messages { Box(Modifier.clickableNoRipple { stay() }) { MessageLine(Message(DROP_HINT)) } }
}

private const val LEAVING_MS = 5_000L

/** In place of the words once `delete` was tapped: [what] is left of it then. `back` should take the question away. */
@Composable
fun RowScope.DeleteQuestion(what: String, onDelete: () -> Unit) = Messages {
    MessageLine(Message(what))
    TextAction("delete for good", Tone.Primary, size = 14, onClick = onDelete)
}

/** For pages that work without the watch. */
fun awayMessage(state: WatchUiState): Message? = if (state.connected) null else Message(notConnectedHint(state.model))

/** A turning ring, a green check or a red cross. */
@Composable
private fun SignIcon(sign: Sign, modifier: Modifier) {
    if (sign == Sign.Going) {
        val turn by rememberInfiniteTransition(label = "sending").animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "turn")
        Canvas(modifier) {
            val line = 1.8.dp.toPx()
            drawArc(
                Ink.Secondary, turn, 270f, useCenter = false, topLeft = Offset(line / 2, line / 2),
                size = Size(size.width - line, size.height - line), style = Stroke(line, cap = StrokeCap.Round),
            )
        }
        return
    }
    val good = sign == Sign.Done
    Canvas(modifier.semantics { contentDescription = if (good) "done" else "failed" }) {
        drawCircle(if (good) Ink.Live else Ink.Failed)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(
            Ink.Background, Offset(size.width * x1, size.height * y1), Offset(size.width * x2, size.height * y2), 1.6.dp.toPx(), StrokeCap.Round,
        )
        if (good) {
            line(.28f, .53f, .44f, .68f)
            line(.44f, .68f, .73f, .35f)
        } else {
            line(.34f, .34f, .66f, .66f)
            line(.66f, .34f, .34f, .66f)
        }
    }
}

private const val UNDER = " › "

/**
 * Module layout: small title top-left, content anchored to the bottom (scrolls if too tall), `back` bottom-right.
 * Pass [scroll] = false for content with its own scrolling list. [besideBack] stands at the left in one row with `back`, and takes the width left over.
 */
@Composable
fun ModuleScaffold(
    /** With the pages above it, as `settings › units`. */
    title: String,
    /** Null where there is no page to go back to. */
    onBack: (() -> Unit)?,
    scroll: Boolean = true,
    besideBack: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (onBack != null) BackHandler(onBack = onBack)
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(start = 22.dp, end = 22.dp, top = 24.dp, bottom = 32.dp),
    ) {
        val parents = title.substringBeforeLast(UNDER, "").let { if (it.isEmpty()) it else it + UNDER }
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = Ink.Muted)) { append(parents) }
                append(title.removePrefix(parents))
            },
            color = Ink.Strong, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        )
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 12.dp), contentAlignment = Alignment.BottomStart) {
            val scrolling = if (scroll) Modifier.scrollsWithFade() else Modifier
            Column(Modifier.fillMaxWidth().then(scrolling), content = content)
        }
        if (besideBack == null) {
            Spacer(Modifier.padding(top = 20.dp))
            if (onBack != null) BackAtRight(onBack)
        } else {
            Row(Modifier.fillMaxWidth().padding(top = 14.dp)) {
                // As high with a message as with a word, so that the page stays where it is.
                Box(Modifier.alignByBaseline().width(0.dp).clearAndSetSemantics {}) { MenuWord(" ", Tone.Dim) }
                besideBack()
                if (onBack != null) Box(Modifier.alignByBaseline()) { TextAction("back", Tone.Dim, onClick = onBack) }
            }
        }
    }
}

/** `back` where it is on every page. */
@Composable
fun ColumnScope.BackAtRight(onBack: () -> Unit) =
    Box(Modifier.align(Alignment.End)) { TextAction("back", Tone.Dim, onClick = onBack) }

/** Scrolls up and down. While there is more below, what is at the lower edge fades out. */
@Composable
fun Modifier.scrollsWithFade(): Modifier {
    val state = rememberScrollState()
    return fadesBelow(state.canScrollForward).verticalScroll(state)
}

/** What is at the lower edge fades out while there is [more] below. */
@Composable
fun Modifier.fadesBelow(more: Boolean): Modifier {
    val fade by animateFloatAsState(if (more) 1f else 0f, label = "more below")
    return this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen } // so that only this is faded, not what is behind it
        .drawWithContent {
            drawContent()
            if (fade > 0f) {
                val from = (size.height - FADE.toPx()).coerceAtLeast(0f)
                val mask = Brush.verticalGradient(listOf(Color.Black, Color.Black.copy(alpha = 1f - fade)), startY = from, endY = size.height)
                drawRect(mask, blendMode = BlendMode.DstIn)
            }
        }
}

private val FADE = 72.dp

/** Above the rows that belong together. */
@Composable
fun PartTitle(text: String) = Text(text, fontSize = 13.sp, color = Ink.Secondary, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))

/** Full-width row with a thin divider above it, unless [line] is false. */
@Composable
fun LineRow(onClick: (() -> Unit)? = null, modifier: Modifier = Modifier, line: Boolean = true, content: @Composable RowScope.() -> Unit) {
    Column(modifier.fillMaxWidth()) {
        if (line) HorizontalDivider(color = Ink.Divider, thickness = 1.dp)
        Row(
            Modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/** The choices side by side, `off | once | repeating`; the chosen one, if any, is bold. */
@Composable
fun Options(names: List<String>, chosen: Int?, enabled: Boolean = true, onChoose: (Int) -> Unit) {
    val side = if (names.all { it.length == 1 }) 18.dp else 10.dp // room to tap
    Row(verticalAlignment = Alignment.CenterVertically) {
        names.forEachIndexed { i, name ->
            if (i > 0) Text("|", color = Ink.Dim, fontSize = 16.sp)
            val on = i == chosen
            Box(
                Modifier
                    .selectable(on, enabled = enabled, role = Role.RadioButton) { if (!on) onChoose(i) }
                    .padding(start = if (i == 0) 0.dp else side, end = if (i == names.lastIndex) 0.dp else side, top = 4.dp, bottom = 4.dp),
                contentAlignment = if (i == names.lastIndex) Alignment.CenterEnd else Alignment.Center, // in line with the switches of other rows
            ) {
                // Bold is wider: always take up that much, so that nothing moves.
                Text(name, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.alpha(0f).clearAndSetSemantics {})
                Text(name, fontSize = 18.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, color = if (on) Ink.Primary else Ink.Secondary)
            }
        }
    }
}

/** What a row is about, with a [note] below it if there is something to say. */
@Composable
fun RowScope.RowLabel(label: String, note: String? = null) {
    Column(Modifier.weight(1f)) {
        Text(label, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        note?.let { Hint(it) }
    }
}

/** A row with [Options]. */
@Composable
fun OptionRow(label: String, names: List<String>, chosen: Int?, enabled: Boolean = true, note: String? = null, onChoose: (Int) -> Unit) {
    LineRow {
        RowLabel(label, note)
        Options(names, chosen, enabled, onChoose)
    }
}

/** Minimal pill-shaped on/off switch. */
@Composable
fun PillSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val knob by animateDpAsState(if (checked) 16.dp else 2.dp, label = "knob")
    Box(
        Modifier
            .size(width = 34.dp, height = 20.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (checked) Ink.Primary else Ink.Divider)
            .clickable { onChange(!checked) },
    ) {
        Box(
            Modifier
                .offset(x = knob, y = 2.dp)
                .size(16.dp)
                .clip(CircleShape)
                .background(if (checked) Ink.Background else Ink.Dim),
        )
    }
}

fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier = this.clickable(
    interactionSource = null,
    indication = null,
    onClick = onClick,
)
