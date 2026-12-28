package com.kotaksempit.laras.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kotaksempit.laras.AppState
import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.data.WatchId
import kotlin.math.abs
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Where the watch is on the screen, and how large. */
data class PhotoPlace(val x: Float, val y: Float, val width: Float, val height: Float)

private const val DIMMED = 0.55f // so that the menu stands out
private const val IN_VIEW = 2 / 3f // of the watch; the rest is beyond the edge

/** On the right half of the screen and in the middle of its height, in the shape it has: [aspect] is width by height. */
fun photoPlace(screenWidth: Float, screenHeight: Float, aspect: Float): PhotoPlace {
    val width = minOf(screenWidth / 2 / IN_VIEW, screenHeight * 0.8f * aspect)
    val height = width / aspect
    return PhotoPlace(screenWidth - width * IN_VIEW, (screenHeight - height) / 2, width, height)
}

private const val ROUNDS = 10_000 // nobody swipes that far

/** The page nearest to [from] that shows number [to] of [count] watches, as they come round again and again. */
fun nearestPage(from: Int, to: Int, count: Int): Int {
    val on = (to - from).mod(count)
    return if (2 * on > count || 2 * on == count && to < from % count) from + on - count else from + on
}

/** A page for each watch, side by side in the order of the list, and after the last comes the first again. */
@Composable
fun HomeScreen(
    app: AppState,
    state: WatchUiState,
    items: (WatchUiState) -> List<MenuItem>,
    onSelect: (WatchId) -> Unit,
    onAdd: () -> Unit,
    onDebug: () -> Unit,
) {
    val ids = app.watches.map { it.id }
    key(ids) {
        val rounds = if (ids.size > 1) ROUNDS else 1
        val pager = rememberPagerState(initialPage = rounds / 2 * ids.size + ids.indexOf(state.id).coerceAtLeast(0)) { rounds * ids.size }
        val scope = rememberCoroutineScope()
        // From where it is going to stop, so that the watch is selected before anything on its page can be tapped.
        LaunchedEffect(pager) { snapshotFlow { pager.targetPage }.drop(1).collect { onSelect(ids[it % ids.size]) } }
        // Selected in another way, as a new watch is.
        LaunchedEffect(state.id) {
            snapshotFlow { pager.isScrollInProgress }.first { !it }
            val at = ids.indexOf(state.id)
            if (at >= 0) nearestPage(pager.currentPage, at, ids.size).let { if (it != pager.currentPage) pager.scrollToPage(it) }
        }
        HorizontalPager(
            pager, Modifier.fillMaxSize(),
            beyondViewportPageCount = 1, // with its picture there already
            userScrollEnabled = ids.size > 1,
        ) { page ->
            val watch = app.watches[page % ids.size]
            WatchHome(
                app, watch, items(watch), here = pager.settledPage == page,
                // The picture goes beyond the page, onto the next one.
                nearness = { 1 - abs(pager.getOffsetDistanceInPages(page)).coerceIn(0f, 1f) },
                onSelect = { id -> scope.launch { pager.animateScrollToPage(nearestPage(pager.currentPage, ids.indexOf(id), ids.size)) } }, onAdd, onDebug,
            )
        }
    }
}

@Composable
private fun WatchHome(
    app: AppState,
    state: WatchUiState,
    items: List<MenuItem>,
    here: Boolean,
    nearness: () -> Float,
    onSelect: (WatchId) -> Unit,
    onAdd: () -> Unit,
    onDebug: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        watchPicture(state.id)?.let { painter ->
            val place = photoPlace(maxWidth.value, maxHeight.value, painter.intrinsicSize.run { width / height })
            Image(
                painter,
                contentDescription = null,
                modifier = Modifier
                    .offset(place.x.dp, place.y.dp)
                    .requiredSize(place.width.dp, place.height.dp)
                    .graphicsLayer {
                        compositingStrategy = CompositingStrategy.Offscreen
                        alpha = DIMMED * nearness()
                    }
                    .drawWithContent {
                        drawContent()
                        drawRect(Brush.verticalGradient(0.5f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
                    },
            )
        }
        Box(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(start = 22.dp, end = 22.dp, top = 24.dp, bottom = 33.dp), // the last word is where other pages have theirs beside `back`
        ) {
            var menu by remember { mutableIntStateOf(0) }
            var covered by remember { mutableStateOf(false) }
            if (!covered) TextMenu(items, Modifier.align(Alignment.BottomStart).onSizeChanged { menu = it.height })
            WatchSwitcher(app, state, here, above = with(LocalDensity.current) { menu.toDp() }, onCover = { covered = it }, onSelect, onAdd, onDebug)
        }
    }
}

@Composable
fun ConnectedBadge() {
    Text(
        "connected",
        color = Ink.Live,
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .border(1.dp, Ink.LiveEdge, RoundedCornerShape(50))
            .padding(horizontal = 7.dp, vertical = 1.dp),
    )
}
