package com.kotaksempit.laras.ui

import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Box
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.data.Run
import com.kotaksempit.laras.data.WatchId
import com.kotaksempit.laras.data.ShownDistance
import com.kotaksempit.laras.data.shownDistance
import com.kotaksempit.laras.data.tcx
import com.kotaksempit.laras.data.tcxName
import com.kotaksempit.laras.protocol.Setting
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val NO_RUN = Long.MIN_VALUE
private const val LOW_SCREEN_DP = 560

/** What the phone knows about a run besides the run itself. */
private class PathInfo(val distance: ShownDistance?, val hasPath: Boolean)

@Composable
fun RunsScreen(state: WatchUiState, onBack: () -> Unit) {
    val store = remember(state.id) { Watch.runs(state.id) }
    val runs by store.runs.collectAsState()
    LaunchedEffect(store) { store.load() }
    val all = runs ?: return
    val zone = ZoneId.systemDefault()
    val units = state.units
    val h24 = state.h24()
    // Read once a run is shown, and kept while this page is open. Until then: the watch's own distance.
    val paths = remember { mutableStateMapOf<Long, PathInfo>() }
    val list = rememberLazyListState()

    suspend fun read(run: Run) {
        val path = store.path(run)
        paths[run.start] = PathInfo(shownDistance(run, path), path != null)
    }

    fun known(run: Run) = paths[run.start] ?: PathInfo(shownDistance(run, null), hasPath = false)

    @Composable
    fun info(run: Run): PathInfo {
        LaunchedEffect(run) { read(run) }
        return known(run)
    }

    // The graph needs the distances of all runs in it, also of those further down.
    val today = LocalDate.now(zone)
    LaunchedEffect(all) {
        val first = RunSpan.entries.minOf { firstDay(it, today) }.atStartOfDay(zone).toEpochSecond()
        all.filter { it.start >= first && it.start !in paths }.forEach { read(it) }
    }
    var span by rememberSaveable { mutableStateOf(RunSpan.Week) }

    var chosen by rememberSaveable { mutableLongStateOf(NO_RUN) }
    val run = all.find { it.start == chosen }
    if (run != null) {
        OneRun(state.id, run, info(run), zone, units, h24) { chosen = NO_RUN }
        return
    }
    var settings by rememberSaveable { mutableStateOf(false) }
    if (settings && state.model.hasProfile) return WorkoutSettings(state) { settings = false }
    ModuleScaffold(
        "runs",
        onBack,
        scroll = false,
        besideBack = if (!state.model.hasProfile) null else {
            { WordAndMessage("settings", null) { settings = true } }
        },
    ) {
        val top = @Composable {
            if (all.isEmpty()) {
                Text("no runs yet", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink.Secondary)
                Hint("start one with the watch's run timer, and save it there")
            } else {
                // As on the watch: its goal for the month is a distance or a time.
                val goal = MonthGoal(state.setting(Setting.MONTH_SHOWN) == 1, state.setting(Setting.MONTH_DISTANCE), state.setting(Setting.MONTH_TIME))
                RunTotalsView(runTotals(all, span, today, zone, units.miles, goal) { known(it).distance?.km }, span) { span = it }
                Spacer(Modifier.height(8.dp))
            }
            // As high without the message, so that nothing moves.
            Box(Modifier.fillMaxWidth().height(20.dp), contentAlignment = Alignment.TopEnd) { awayMessage(state)?.let { Hint(it.text, Ink.Dim) } }
        }
        // A phone held sideways has no room for a list below the graph: there both scroll.
        val low = LocalConfiguration.current.screenHeightDp < LOW_SCREEN_DP
        if (!low) top()
        // Without keys: at the top, a new run shows at once instead of being added out of sight.
        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().fadesBelow(list.canScrollForward), state = list) {
            if (low) item { Column { top() } }
            items(all) { r ->
                LineRow(onClick = { chosen = r.start }) {
                    Column {
                        Text(runTitle(r, zone, h24), fontSize = 16.sp, color = Ink.Secondary)
                        Text(runSummary(r, info(r).distance, units), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun OneRun(id: WatchId, run: Run, info: PathInfo, zone: ZoneId, units: Units, h24: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var deleting by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(failed) {
        if (failed) {
            delay(MESSAGE_MS)
            failed = false
        }
    }
    ModuleScaffold("runs › run", onBack = { if (deleting) deleting = false else onClose() }, besideBack = {
        when {
            deleting -> DeleteQuestion(if (info.hasPath) "the watch keeps the run, not its path" else "the watch keeps its own copy") {
                onClose()
                Watch.scope.launch(Dispatchers.IO) {
                    Watch.runs(id).delete(run.start)
                    shareDir(context).deleteRecursively()
                }
            }
            failed -> Messages { MessageLine(Message("the file could not be made", Sign.Failed)) }
            else -> WordsThen {
                BottomWord("save file", Tone.Secondary) { scope.launch { failed = runCatching { shareRun(context, id, run, zone) }.isFailure } }
                BottomWord("delete", Tone.Secondary) { deleting = true }
            }
        }
    }) { RunDetails(id, run, info, zone, units, h24) }
}

@Composable
private fun RunDetails(id: WatchId, run: Run, info: PathInfo, zone: ZoneId, units: Units, h24: Boolean) {
    BigNumber(info.distance?.let { kmText(it.km, units.miles) } ?: "no distance")
    Hint(runTitle(run, zone, h24))
    Spacer(Modifier.height(8.dp))
    runDetails(run, info.distance, units).forEach { Text(it, fontSize = 18.sp, color = Ink.Secondary) }
    Spacer(Modifier.height(8.dp))
    if (info.distance?.byPhone == true) Hint("measured by phone")
    Hint(if (info.hasPath) "path saved" else "no path recorded")
    if (!run.complete) Hint("some of this run could not be read")
    RunGraphView(run, units.miles)
    Spacer(Modifier.height(20.dp))
    OptionRow("type", listOf("walk", "run"), if (run.walk) 0 else 1, note = "for health connect and saved files") {
        Watch.act { Watch.setWalk(id, run.start, it == 0) }
    }
}

/** Holds the last shared run, path included. */
private fun shareDir(context: Context) = File(context.cacheDir, "share")

/** Offers the run as a file, to keep or to upload to Strava. */
private suspend fun shareRun(context: Context, id: WatchId, run: Run, zone: ZoneId) {
    val file = withContext(Dispatchers.IO) {
        val dir = shareDir(context)
        dir.deleteRecursively()
        dir.mkdirs()
        File(dir, tcxName(run, zone)).apply { writeText(tcx(run, Watch.runs(id).path(run))) }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.share", file)
    val send = Intent(Intent.ACTION_SEND).setType("application/vnd.garmin.tcx+xml").putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, null))
}
