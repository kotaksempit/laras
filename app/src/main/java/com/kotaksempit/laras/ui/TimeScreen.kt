package com.kotaksempit.laras.ui

import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.protocol.SummerTime
import com.kotaksempit.laras.protocol.ZoneEdits
import com.kotaksempit.laras.protocol.Zones
import com.kotaksempit.laras.zone.UTC_CITY
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

private val clock = DateTimeFormatter.ofPattern("HH:mm:ss")
private val clock12 = DateTimeFormatter.ofPattern("h:mm:ss")

/** With its [clock] as the watch shows it. */
private class Place(val name: String, val tag: String, val clock: ZoneId?)

private val SUMMER = listOf("auto", "on", "off") // as in SummerTime

private val SYNCING = Message("syncing…", Sign.Going)

@Composable
fun TimeScreen(state: WatchUiState, onPickCity: () -> Unit, onBack: () -> Unit) {
    var now by remember { mutableStateOf(ZonedDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = ZonedDateTime.now()
            delay(1000 - now.nano / 1_000_000L)
        }
    }
    val scope = rememberCoroutineScope()
    val runner = Watch.runner(state.id)
    val sending by runner.sendingCity.collectAsState()
    val busy by runner.watchBusy.collectAsState()
    var sync by remember { mutableStateOf<Message?>(null) }
    LaunchedEffect(sync) {
        if (sync != null && sync != SYNCING) {
            delay(MESSAGE_MS)
            sync = null
        }
    }
    val waiting = sending > 0 || state.pending.wtCity != null || state.pending.zones != ZoneEdits()
    val city = settingMessage(waiting, state.connected, notKept = false, known = true, busy, state.model, askedJustNow(waiting))
    val message = pageMessage(waiting, sync, city, state.connected, state.model)
    val h24 = state.h24()

    ModuleScaffold("time", onBack, besideBack = {
        WordAndMessage("sync now", message, enabled = state.connected && sync != SYNCING) {
            sync = SYNCING
            scope.launch { sync = if (runner.syncNow()) Message("synced", Sign.Done) else Message("sync failed", Sign.Failed) }
        }
    }) {
        val zones = shownZones(state.snapshot, state.pending)
        val phone = ZoneId.systemDefault()
        val home = Place(homeCityName(Watch.tables, phone), "home", homeClock(Watch.tables, phone, zones?.homeSummer ?: SummerTime.Auto))
        val world = state.snapshot.wtCity?.let { no ->
            val clock = if (zones == null) Watch.tables.zoneForCity(no) else Watch.tables.clockOf(no, zones.worldSummer)
            Place(Watch.tables.cityName(no) ?: "city $no", "world", clock)
        }
        val swapped = zones?.worldOnMain == true && world != null
        val main = if (swapped) world else home
        val there = main.clock?.let { now.withZoneSameInstant(it) } ?: now
        BigNumber(if (h24) withHalf(there.format(clock), "") else withHalf(there.format(clock12), if (there.hour < 12) "am" else "pm"))
        Spacer(Modifier.height(6.dp))
        Text(
            "${main.name.lowercase()} · ${gmtLabel(there.offset)}" + if (swapped) " · world" else "",
            color = Ink.Secondary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(22.dp))
        val small = if (swapped) home else world
        if (small == null) {
            Hint("connect the watch once to read the world city")
        } else {
            // On the main dial the city cannot be replaced.
            CityRow(small.name, small.tag, small.clock, now.toInstant(), h24, onClick = onPickCity.takeUnless { swapped })
            if (zones == null) HorizontalDivider(color = Ink.Divider)
        }
        if (zones != null && world != null) ZoneRows(state, zones, home.name, world.name)
        Spacer(Modifier.height(14.dp))
        Hint("${syncLine(state, h24)} · ${autoLabel(state)}", syncColor(state))
    }
}

@Composable
private fun ZoneRows(state: WatchUiState, zones: Zones, home: String, world: String) {
    fun change(edits: ZoneEdits) {
        Watch.act { Watch.runner(state.id).changeZones(edits) }
    }
    if (state.model.hasTwoDials) OptionRow(
        "main dial", listOf("home", "world"), if (zones.worldOnMain) 1 else 0,
        note = if (zones.worldOnMain) "to pick another city, switch back to home first" else "what the large hands show",
    ) { change(ZoneEdits(worldOnMain = it == 1)) }
    OptionRow("summer time", SUMMER, zones.homeSummer.ordinal, note = home.lowercase()) { change(ZoneEdits(homeSummer = SummerTime.entries[it])) }
    if (zones.world != UTC_CITY) {
        OptionRow("summer time", SUMMER, zones.worldSummer.ordinal, note = world.lowercase()) { change(ZoneEdits(worldSummer = SummerTime.entries[it])) }
    }
}
