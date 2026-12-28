package com.kotaksempit.laras.ui

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.protocol.LatLon
import com.kotaksempit.laras.protocol.TideSetting
import com.kotaksempit.laras.service.mayLocatePhone
import com.kotaksempit.laras.service.phonePosition
import com.kotaksempit.laras.tide.Port
import com.kotaksempit.laras.tide.Ports
import com.kotaksempit.laras.tide.TideCurve
import com.kotaksempit.laras.tide.TideDay
import com.kotaksempit.laras.tide.barHeights
import com.kotaksempit.laras.tide.moonAge
import com.kotaksempit.laras.tide.moonPhase
import com.kotaksempit.laras.tide.sunTimes
import com.kotaksempit.laras.tide.tideDay
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class TidePage { Main, Search, About }

/** The port whose tide the watch shows, and others to put there. */
@Composable
fun TideScreen(state: WatchUiState, onBack: () -> Unit) {
    val runner = Watch.runner(state.id)
    val ports = produceState<Ports?>(null) { value = Watch.ports() }.value ?: return
    var page by rememberSaveable { mutableStateOf(TidePage.Main) }
    // Not saved with the screen: where the phone is should not be kept anywhere.
    var here by remember { mutableStateOf<LatLon?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, state.connected) {
        if (!state.connected) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { Watch.act { runner.readTide() } }
    }
    val context = LocalContext.current
    LaunchedEffect(lifecycle) { // finds nothing if not allowed; then the owner can ask for it with "near me"
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { phonePosition(context)?.let { here = it } }
    }
    val sending by runner.sendingTide.collectAsState()
    val shown = state.snapshot.tide?.takeIf { it.source == TideSetting.SENT_PORT }?.sentPort
    val stateOf = { p: Port -> sendState(p.no, shown, state.pending.tide, sending > 0) }
    val send = { p: Port ->
        Watch.act { runner.sendTide(p.no) }
        page = TidePage.Main
    }

    when (page) {
        TidePage.Main -> TideMain(state, ports, here, onHere = { here = it }, stateOf, send, onPage = { page = it }, onBack)
        TidePage.Search -> PortSearch(ports, stateOf, send) { page = TidePage.Main }
        TidePage.About -> AboutTides { page = TidePage.Main }
    }
}

@Composable
private fun TideMain(
    state: WatchUiState, ports: Ports, here: LatLon?, onHere: (LatLon) -> Unit,
    stateOf: (Port) -> SendState, onSend: (Port) -> Unit, onPage: (TidePage) -> Unit, onBack: () -> Unit,
) {
    val runner = Watch.runner(state.id)
    val sending by runner.sendingTide.collectAsState()
    val busy by runner.tideBusy.collectAsState()
    val tide = state.snapshot.tide
    val waiting = state.pending.tide?.let { ports.find(it)?.name?.lowercase() ?: "a port" }
    var problem by remember { mutableStateOf<String?>(null) } // with finding the phone

    var asked by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(state.pending.tide) { state.pending.tide?.let { asked = it } }
    val arrived = arrived(asked, state.pending.tide, tide?.takeIf { it.source == TideSetting.SENT_PORT }?.sentPort)
    LaunchedEffect(arrived) {
        if (arrived) {
            delay(MESSAGE_MS)
            asked = null
        }
    }
    LaunchedEffect(problem) {
        if (problem != null) {
            delay(MESSAGE_MS)
            problem = null
        }
    }

    ModuleScaffold(
        "tide",
        onBack,
        besideBack = {
            val message = tideMessage(waiting, state.connected, sending > 0, busy)
                ?: asked?.takeIf { arrived }?.let(ports::find)?.let { Message("${it.name.lowercase()} is on the watch", Sign.Done) }
                ?: problem?.takeIf { here == null }?.let { Message(it, Sign.Failed) }
                ?: if (state.connected) null else Message(notConnectedHint(state.model))
            if (message == null) {
                Box(Modifier.weight(1f).alignByBaseline()) { MenuWord("about the data", Tone.Dim, Modifier.clickable { onPage(TidePage.About) }) }
            } else {
                Messages {
                    MessageLine(message)
                    if (waiting != null && (sending == 0 || busy)) {
                        TextAction("don't send", Tone.Secondary, size = 14) { Watch.act { runner.dropTide() } }
                    }
                }
            }
        },
    ) {
        Hint("on the watch")
        Text(tideTitle(tide, ports), fontSize = 28.sp, fontWeight = FontWeight.Bold)
        val shown = tide?.takeIf { it.source == TideSetting.SENT_PORT }?.let { ports.find(it.sentPort) }
        if (shown != null) {
            Hint(portWhere(shown, ports), Ink.Secondary)
            TideToday(shown, state.h24(), state.units.tideFeet)
        }
        Spacer(Modifier.height(28.dp))

        val zone = ZoneId.systemDefault()
        val home = remember(zone) { Watch.tables.homeCityFor(zone)?.let(Watch.tables::positionFor) }
        val from = here ?: home
        val near = remember(from) { from?.let { ports.nearest(it.lat, it.lon) }.orEmpty() }
        Row(Modifier.fillMaxWidth()) {
            Box(Modifier.weight(1f).alignByBaseline()) {
                Hint(if (here != null) "near me" else if (home != null) "near ${homeCityName(Watch.tables, zone).lowercase()}" else "ports")
            }
            if (here == null) {
                Box(Modifier.alignByBaseline()) { NearMe(onHere, onProblem = { problem = it }) }
                Spacer(Modifier.width(24.dp))
            }
            Box(Modifier.alignByBaseline()) { TextAction("search", Tone.Dim, size = 18) { onPage(TidePage.Search) } }
        }
        Spacer(Modifier.height(6.dp))
        near.forEach { (p, km) -> PortRow(p, "${distanceText(km, state.units.miles)} · ${portWhere(p, ports)}", stateOf(p)) { onSend(p) } }
    }
}

/** The next high and low water, the sooner first, and the port's day as bars. */
@Composable
private fun ColumnScope.TideToday(port: Port, h24: Boolean, feet: Boolean) {
    var now by remember { mutableStateOf(Instant.now()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { // at once when the phone is unlocked, as a delay stands still in its sleep
            while (true) {
                now = Instant.now()
                delay(60_000 - System.currentTimeMillis() % 60_000)
            }
        }
    }
    val zone = remember(port) { ZoneId.of(port.zone) }
    val turns = remember(port, now) { TideCurve(port, now).let { listOfNotNull(it.next(high = true), it.next(high = false)) }.sortedBy { it.at } }
    val day = remember(port, now) { tideDay(port, now) }

    Spacer(Modifier.height(16.dp))
    Row {
        turns.forEach { t ->
            Column(Modifier.width(150.dp)) {
                Hint(if (t.high) "high" else "low")
                Text(withHalf(turnTime(t, zone, h24), halfOfDay(t.at, zone, h24)), fontSize = 34.sp, fontWeight = FontWeight.Light)
                Hint(turnDetail(t, now, zone, feet))
            }
        }
    }
    portTimeHint(port, now, ZoneId.systemDefault(), h24)?.let { Hint(it) }
    Spacer(Modifier.height(16.dp))
    // Two pages by turns, so that a swipe to either side shows the other one.
    val pager = rememberPagerState(TURNS / 2) { TURNS }
    // The neighbours are laid out too, so the height is the taller page's and nothing below moves.
    HorizontalPager(pager, pageSpacing = 24.dp, beyondViewportPageCount = 1) { page ->
        if (page % 2 == 0) TideGraph(day, h24) else SunAndMoon(port, now, zone, h24)
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.align(Alignment.CenterHorizontally), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(2) { Box(Modifier.size(5.dp).background(if (pager.currentPage % 2 == it) Ink.Primary else Ink.Dim, CircleShape)) }
    }
    Spacer(Modifier.height(8.dp))
}

const val MESSAGE_MS = 8_000L // how long it is told how something went

private const val TURNS = 1000 // even, and more than anyone swipes

@Composable
private fun TideGraph(day: TideDay, h24: Boolean) = Column {
    val bars = remember(day) { barHeights(day.levels) }
    val rising = day.levels[day.now] < day.levels.getOrElse(day.now + 1) { 2 * day.levels[day.now] - day.levels[day.now - 1] }
    val spoken = "today's tide, ${if (rising) "rising" else "falling"} now"
    Canvas(Modifier.fillMaxWidth().height(96.dp).semantics { contentDescription = spoken }) {
        val slot = size.width / bars.size
        bars.forEachIndexed { i, high ->
            val color = when {
                i == day.now -> Ink.Primary
                i > day.now -> Ink.Muted
                else -> Ink.FillEnd
            }
            bar(color, i, slot, size.height * high.toFloat())
        }
    }
    Spacer(Modifier.height(4.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        dayHours(h24).forEach { Text(it, fontSize = 10.sp, color = Ink.Muted) }
    }
}

/** For the port and its day, like the watch's own. */
@Composable
private fun SunAndMoon(port: Port, now: Instant, zone: ZoneId, h24: Boolean) {
    val today = now.atZone(zone).toLocalDate()
    val sun = remember(port, today) { sunTimes(port.lat, port.lon, today, zone) }
    val age = remember(now) { moonAge(now) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= SKY_WIDTH * 3
        val sunWidth = if (wide) SKY_WIDTH else maxWidth * 0.3f // the moon's phase has the longest name
        Row {
            listOf("sunrise" to sun?.rise, "sunset" to sun?.set).forEachIndexed { i, (label, at) ->
                val time = withHalf(at?.let { clockTime(it, zone, h24) } ?: "–", at?.let { halfOfDay(it, zone, h24) }.orEmpty())
                InTheSky(label, time, wide, Modifier.width(sunWidth)) { Sun(setting = i == 1, it) }
            }
            InTheSky(moonPhase(age).title, withHalf(String.format(Locale.ROOT, "%.1f", age), "days old"), wide, Modifier.weight(1f)) { Moon(age, it) }
        }
    }
}

private val SKY_WIDTH = 150.dp // as the high and low water above

/** Its [picture] beside the number if the page is [wide], else above it: a phone has no room for three of them. */
@Composable
private fun InTheSky(label: String, number: AnnotatedString, wide: Boolean, modifier: Modifier, picture: @Composable (Modifier) -> Unit) = Column(modifier) {
    Hint(label)
    if (wide) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            picture(Modifier.size(26.dp))
            Spacer(Modifier.width(8.dp))
            Text(number, fontSize = 34.sp, fontWeight = FontWeight.Light)
        }
    } else {
        Spacer(Modifier.height(6.dp))
        picture(Modifier.size(26.dp))
        Text(
            number, Modifier.padding(end = 8.dp), fontWeight = FontWeight.Light, maxLines = 1, softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = 20.sp, maxFontSize = 34.sp, stepSize = 1.sp), // large text on a narrow phone
        )
    }
}

/** As on the watch: the sun with its rays, or [setting] over its reflection on the water. */
@Composable
private fun Sun(setting: Boolean, modifier: Modifier) = Canvas(modifier) {
    val line = 2.dp.toPx()
    val r = size.width * 0.22f
    val middle = if (setting) Offset(center.x, size.height * 0.56f) else center
    if (setting) {
        drawArc(Ink.Primary, 180f, 180f, useCenter = true, topLeft = middle - Offset(r, r), size = Size(2 * r, 2 * r))
    } else {
        drawCircle(Ink.Primary, r, middle)
    }
    for (i in 0..<if (setting) 5 else 8) { // from the left over the top
        val angle = PI + i * PI / 4
        val out = Offset(cos(angle).toFloat(), sin(angle).toFloat())
        drawLine(Ink.Primary, middle + out * (r * 1.55f), middle + out * (size.width / 2 - line / 2), line, StrokeCap.Round)
    }
    if (setting) listOf(0.34f, 0.2f, 0.08f).forEachIndexed { i, half ->
        val y = middle.y + size.height * (0.13f + 0.14f * i)
        drawLine(Ink.Primary, Offset(center.x - size.width * half, y), Offset(center.x + size.width * half, y), line, StrokeCap.Round)
    }
}

/** The moon as seen from the north, as the watch draws it everywhere. */
@Composable
private fun Moon(age: Double, modifier: Modifier) = Canvas(modifier) {
    val edge = cos(2 * PI * age / 29.53).toFloat() // where the shadow ends: 1 at the right rim, -1 at the left
    drawCircle(Ink.FillEnd)
    val lit = Path().apply {
        arcTo(Rect(Offset.Zero, size), -90f, 180f, forceMoveTo = true)
        val half = size.width / 2 * abs(edge)
        arcTo(Rect(center.x - half, 0f, center.x + half, size.height), 90f, if (edge > 0) -180f else 180f, forceMoveTo = false)
    }
    scale(if (age > 29.53 / 2) -1f else 1f, 1f) { drawPath(lit, Ink.Primary) }
}

/** Asks for the permission if needed, then finds the phone. Without permission or a position, the list stays as it is. */
@Composable
private fun NearMe(onHere: (LatLon) -> Unit, onProblem: (String?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var looking by remember { mutableStateOf(false) }

    fun look() {
        if (looking) return
        looking = true
        onProblem(null)
        scope.launch {
            try {
                val found = phonePosition(context)
                if (found != null) onHere(found) else onProblem("no location found. is it turned on?")
            } finally {
                looking = false
            }
        }
    }

    val ask = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        if (granted) look() else onProblem("location is not allowed. you can change that in android's settings")
    }
    TextAction(if (looking) "looking…" else "near me", Tone.Dim, size = 18) {
        if (mayLocatePhone(context)) look() else ask.launch(ACCESS_COARSE_LOCATION)
    }
}

@Composable
private fun PortRow(p: Port, detail: String, state: SendState, onSend: () -> Unit) {
    LineRow {
        Column(Modifier.weight(1f)) {
            Text(p.name.lowercase(), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Hint(detail)
        }
        Spacer(Modifier.width(16.dp))
        when (state) {
            SendState.There -> Hint("on the watch")
            SendState.Going -> Hint("sending…", Ink.Strong)
            SendState.Ready, SendState.Blocked -> TextAction("send", size = 20, enabled = state == SendState.Ready, onClick = onSend)
        }
    }
}

@Composable
private fun PortSearch(ports: Ports, stateOf: (Port) -> SendState, onSend: (Port) -> Unit, onBack: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val results = remember(query) { ports.search(query) }

    ModuleScaffold("tide › search", onBack, scroll = false) {
        if (results.isEmpty()) Hint("no such port")
        SearchResults(query, results) { p -> PortRow(p, portWhere(p, ports), stateOf(p)) { onSend(p) } }
        Spacer(Modifier.height(12.dp))
        SearchField(query) { query = it }
    }
}

@Composable
private fun AboutTides(onBack: () -> Unit) {
    val context = LocalContext.current
    val text = remember { context.assets.open("tides/credit.txt").reader().use { it.readText().trim() } }
    ModuleScaffold("tide › about the data", onBack) { Hint(text, Ink.Secondary) }
}
