package com.kotaksempit.laras.ui

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.data.Outline
import com.kotaksempit.laras.data.PictureResult
import com.kotaksempit.laras.data.WatchPictures
import com.kotaksempit.laras.data.casioPictures
import com.kotaksempit.laras.data.placeOf
import com.kotaksempit.laras.data.WatchId
import com.kotaksempit.laras.protocol.WatchModel
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the main page shows of the watch [id]. Null if nothing is chosen, and while it is being read. */
@Composable
fun watchPicture(id: WatchId): Painter? = picture(id) { shown(id)?.let(::read) }

/** Read again whenever another picture is used; until then the one before stays. */
@Composable
private fun picture(vararg of: Any, read: WatchPictures.() -> Bitmap?): Painter? {
    val changes by Watch.pictures.changes.collectAsState()
    val picture by produceState<Painter?>(null, *of, changes) {
        value = withContext(Dispatchers.IO) { Watch.pictures.read() }?.let { BitmapPainter(it.asImageBitmap()) }
    }
    return picture
}

private val HEIGHT = 280.dp
private val EACH = 200.dp

/** All colors of the watch side by side, and at the right end the owner's own picture. The one in the middle is on the main page. */
@Composable
fun WatchPictureScreen(state: WatchUiState, onBack: () -> Unit) {
    val id = state.id
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val changes by Watch.pictures.changes.collectAsState()
    val hasOwn = remember(id, changes) { Watch.pictures.own(id) != null }
    val known = remember(id) { casioPictures(id.model) }
    val pager = rememberPagerState(initialPage = remember { placeOf(Watch.pictures.chosen(id), known) }) { known.size + 1 }
    val atOwn = pager.currentPage == known.size

    LaunchedEffect(id) {
        snapshotFlow { pager.settledPage }.collect { page -> withContext(Dispatchers.IO) { Watch.pictureFetches.choose(id, known.getOrNull(page)) } }
    }
    // All of them at once, those next to the middle first and a few at a time.
    LaunchedEffect(id) {
        val next = known.sortedBy { abs(known.indexOf(it) - pager.currentPage) }.iterator()
        repeat(4) {
            launch(Dispatchers.IO) {
                while (isActive) Watch.pictures.preview(synchronized(next) { if (next.hasNext()) next.next() else null } ?: break)
            }
        }
    }
    val outline by produceState<Outline?>(null, id) { value = withContext(Dispatchers.IO) { Watch.pictures.outline(known.first()) } }
    val news = Watch.pictureFetches.news.collectAsState().value[id]
    var ownNews by remember { mutableStateOf<Message?>(null) }
    LaunchedEffect(news, ownNews) {
        if (news == PictureResult.Getting || ownNews?.sign == Sign.Going) return@LaunchedEffect
        delay(MESSAGE_MS)
        news?.let { Watch.pictureFetches.seen(id, it) }
        ownNews = null
    }
    val message = if (atOwn) ownNews else news?.let(::pictureMessage)

    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            ownNews = Message("reading the picture…", Sign.Going)
            scope.launch { ownNews = pictureMessage(withContext(Dispatchers.IO) { Watch.pictures.take(context, uri, id) }) }
        }
    }
    val choose = { chooser.launch(arrayOf("image/png", "image/webp", "image/avif")) }

    ModuleScaffold("settings › ${state.name} › watch picture", onBack, besideBack = {
        if (message != null) {
            Messages { MessageLine(message) }
        } else {
            WordsThen {
                if (atOwn) {
                    BottomWord("choose", Tone.Primary) { choose() }
                    if (hasOwn) BottomWord("remove", Tone.Secondary) { scope.launch(Dispatchers.IO) { Watch.pictures.remove(id) } }
                }
            }
        }
    }) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            HorizontalPager(
                pager,
                Modifier
                    .fillMaxWidth()
                    .height(HEIGHT)
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                    .drawWithContent {
                        drawContent()
                        val sides = Brush.horizontalGradient(0f to Color.Transparent, 0.2f to Color.Black, 0.8f to Color.Black, 1f to Color.Transparent)
                        drawRect(sides, blendMode = BlendMode.DstIn)
                    },
                contentPadding = PaddingValues(horizontal = (maxWidth - EACH) / 2),
                pageSize = PageSize.Fixed(EACH),
                beyondViewportPageCount = 1,
            ) { page ->
                val color = known.getOrNull(page)
                val painter = if (color == null) {
                    picture(id) { own(id)?.let(::read) }
                } else {
                    picture(id, color.name) { shown(id)?.takeIf { chosen(id) == color.name }.let { it ?: preview(color) }?.let(::read) }
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .fillMaxHeight()
                        .graphicsLayer {
                            val near = 1 - abs(pager.getOffsetDistanceInPages(page)).coerceIn(0f, 1f)
                            alpha = lerp(0.3f, 1f, near)
                            lerp(0.72f, 1f, near).let { scaleX = it; scaleY = it }
                        }
                        .semantics { contentDescription = color?.run { "$name, $look" } ?: "your own picture" }
                        .clickable(remember { MutableInteractionSource() }, indication = null) {
                            when {
                                page != pager.currentPage -> scope.launch { pager.animateScrollToPage(page) }
                                color == null -> choose()
                                else -> scope.launch(Dispatchers.IO) { Watch.pictureFetches.choose(id, color) } // once more if it did not work
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (painter != null) Image(painter, contentDescription = null, Modifier.fillMaxWidth().fillMaxHeight())
                    else LineDrawing(id.model, outline, plus = color == null)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            val color = known.getOrNull(pager.currentPage)
            Text(color?.name ?: "your own", color = Ink.Primary, fontSize = 20.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            Hint(color?.look ?: "a png or webp with a transparent background")
        }
    }
}

/** What is inside the outline, from 0 to 1 across the watch: its bezel, its display and where the middle of that is. */
private class Face(val middle: Offset, val lines: List<Path.(Size) -> Unit>)

private fun corners(vararg at: Pair<Float, Float>): Path.(Size) -> Unit = { size ->
    at.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x * size.width, y * size.height) else lineTo(x * size.width, y * size.height) }
    close()
}

private fun ring(middle: Offset, radius: Float): Path.(Size) -> Unit = { size ->
    addOval(Rect(Offset(middle.x * size.width, middle.y * size.height), radius * size.height))
}

private val faces = mapOf(
    WatchModel.GBX_100 to Face(
        Offset(0.48f, 0.488f),
        listOf(
            corners(
                0.205f to 0.219f, 0.737f to 0.219f, 0.908f to 0.39f, 0.908f to 0.592f,
                0.749f to 0.756f, 0.194f to 0.756f, 0.055f to 0.592f, 0.055f to 0.39f,
            ),
            corners(
                0.269f to 0.298f, 0.685f to 0.298f, 0.806f to 0.4f, 0.806f to 0.585f,
                0.685f to 0.681f, 0.269f to 0.681f, 0.15f to 0.585f, 0.15f to 0.4f,
            ),
        ),
    ),
    WatchModel.MTG_B4000 to Offset(0.448f, 0.481f).let { Face(it, listOf(ring(it, 0.288f), ring(it, 0.215f))) },
)

/** The watch in thin lines, without its [outline] until there is one; with a [plus] where a picture can be added. */
@Composable
private fun LineDrawing(model: WatchModel, outline: Outline?, plus: Boolean) =
    Canvas(Modifier.fillMaxHeight().aspectRatio(outline?.aspect ?: 0.67f, matchHeightConstraintsFirst = true)) {
        val thin = 1.dp.toPx()
        if (outline != null) {
            val around = Path().apply {
                outline.points.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x * size.width, y * size.height) else lineTo(x * size.width, y * size.height) }
                close()
            }
            drawPath(around, Ink.Secondary, style = Stroke(thin, join = StrokeJoin.Round))
        }
        val face = faces.getValue(model)
        face.lines.forEachIndexed { i, line ->
            val round = PathEffect.cornerPathEffect(0.05f * size.height)
            drawPath(Path().apply { line(size) }, if (i == 0) Ink.Secondary else Ink.Dim, style = Stroke(thin, pathEffect = round))
        }
        if (plus) {
            val middle = Offset(face.middle.x * size.width, face.middle.y * size.height)
            val arm = 10.dp.toPx()
            drawLine(Ink.Primary, middle - Offset(arm, 0f), middle + Offset(arm, 0f), 2.dp.toPx(), StrokeCap.Round)
            drawLine(Ink.Primary, middle - Offset(0f, arm), middle + Offset(0f, arm), 2.dp.toPx(), StrokeCap.Round)
        }
    }

private fun pictureMessage(result: PictureResult): Message = when (result) {
    PictureResult.Getting -> Message("getting it from casio.com…", Sign.Going)
    PictureResult.Saved -> Message("saved", Sign.Done)
    PictureResult.WrongType -> Message("only png, webp or avif", Sign.Failed)
    PictureResult.NotTransparent -> Message("its background is not transparent", Sign.Failed)
    PictureResult.FlatAvif -> Message("no transparency in this avif, try a png", Sign.Failed)
    PictureResult.NotThere -> Message("casio.com does not have it any more", Sign.Failed)
    PictureResult.NoConnection -> Message("casio.com can not be reached", Sign.Failed)
    PictureResult.Unreadable -> Message("that picture could not be read", Sign.Failed)
}
