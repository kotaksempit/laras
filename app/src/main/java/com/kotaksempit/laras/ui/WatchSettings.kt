package com.kotaksempit.laras.ui

import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.mutableStateMapOf
import android.text.format.DateFormat
import androidx.compose.foundation.layout.RowScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.protocol.Profile
import com.kotaksempit.laras.protocol.Setting
import com.kotaksempit.laras.protocol.WatchModel
import com.kotaksempit.laras.protocol.given
import com.kotaksempit.laras.protocol.withFeet
import com.kotaksempit.laras.protocol.withPounds
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val DISPLAY = listOf(
    Setting.AUTO_LIGHT, Setting.LONG_LIGHT, Setting.LIGHT_TIME, Setting.SCREEN_OFF_HOUR, Setting.BUTTON_SOUND, Setting.BUTTON_VIBRATION,
)
private const val PLACES = 3

/** Taps this close together go to the watch as one change. */
private const val SETTLE_MS = 800L
private const val READ_AGAIN_MS = 10_000L
private const val READ_AGAIN_MOST_MS = 300_000L

private class Alert(val label: String, val note: String, val state: Setting, val after: Setting)

private val ALERTS = listOf(
    Alert("calories", "when you have burned this much", Setting.CALORIES_ALERT, Setting.CALORIES_AFTER),
    Alert("time 1", "when you have run this long", Setting.TIME_1_ALERT, Setting.TIME_1_AFTER),
    Alert("time 2", "a second time, separate from time 1", Setting.TIME_2_ALERT, Setting.TIME_2_AFTER),
)
private val ALERT_SETTINGS = ALERTS.flatMap { listOf(it.state, it.after) }
private val MONTH = listOf(Setting.MONTH_DISTANCE, Setting.MONTH_TIME, Setting.MONTH_SHOWN)
private val WORKOUT = listOf(Setting.AUTO_LAP, Setting.LAP_DISTANCE, Setting.LAP_SCREEN, Setting.AUTO_PAUSE) + Setting.FACES + ALERT_SETTINGS + MONTH
private val UNITS = listOf(Setting.HOUR_24, Setting.MILES, Setting.TIDE_FEET)

/** Runs [block] whenever the watch gets connected or the app is opened again: something may have been changed on the watch. */
@Composable
fun WhenConnected(state: WatchUiState, block: suspend () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val now by rememberUpdatedState(block)
    LaunchedEffect(lifecycle, state.connected) {
        if (state.connected) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { now() }
    }
}

/** Asks for [settings] again and again until the watch has told them, as the page says "reading" meanwhile. */
suspend fun readUntilTold(state: WatchUiState, settings: List<Setting>) {
    var pause = READ_AGAIN_MS
    while (!Watch.runner(state.id).readSettings(settings)) {
        delay(pause)
        pause = (pause * 2).coerceAtMost(READ_AGAIN_MOST_MS)
    }
}

/** As chosen here, or else as last seen on the watch; null if not known. */
fun WatchUiState.setting(s: Setting): Int? = pending.settings[s] ?: snapshot.settings[s]

/** The watch's units, which the app shows too. */
val WatchUiState.units: Units
    get() = Units(
        miles = (setting(Setting.MILES) ?: 0) != 0,
        kJ = snapshot.unitsDue?.joules ?: snapshot.profile?.joules ?: false,
        tideFeet = (setting(Setting.TIDE_FEET) ?: 0) != 0,
    )

/** Whether times are shown as `14:05`: as on the watch, or as on the phone if the watch does not say. */
@Composable
fun WatchUiState.h24(): Boolean = setting(Setting.HOUR_24)?.let { it != 0 } ?: DateFormat.is24HourFormat(LocalContext.current)

fun change(state: WatchUiState, s: Setting, to: (Int) -> Int) {
    Watch.act { Watch.runner(state.id).changeSetting(s, SETTLE_MS, to) }
}

/** For [settings] that belong together. */
fun changeTogether(state: WatchUiState, settings: List<Setting>, to: (Map<Setting, Int>) -> Map<Setting, Int>) {
    Watch.act { Watch.runner(state.id).changeSettings(settings, SETTLE_MS, to) }
}

/** The page of [DisplaySettings], and what it is about. */
fun displayTitle(model: WatchModel): Pair<String, String> =
    if (Setting.SCREEN_OFF_HOUR in model.settings) "display & sound" to "light, screen and buttons" else "light & sound" to "light and buttons"

@Composable
fun DisplaySettings(state: WatchUiState, onBack: () -> Unit) {
    val ours = DISPLAY.filter { it in state.model.settings }
    WhenConnected(state) { readUntilTold(state, ours) }
    ModuleScaffold("settings › ${state.name} › ${displayTitle(state.model).first}", onBack, besideBack = { SettingsNote(state, ours) }) {
        ours.forEach { s ->
            when (s) {
                Setting.AUTO_LIGHT -> SwitchRow(state, "auto light", s, "tilt the watch to light it. turns itself off after 6 hours")
                Setting.LONG_LIGHT -> ChoiceRow(state, "light", s, off = "1.5 s", on = "3 s", note = "how long it stays on")
                Setting.LIGHT_TIME -> OneOfRow(state, "light", s, listOf(3 to "1.5 s", 6 to "3 s"), note = "how long it stays on")
                Setting.SCREEN_OFF_HOUR -> PickRow(state, "screen off from", s, hourInput(state.h24()), "while the watch is not worn")
                Setting.BUTTON_SOUND -> SwitchRow(state, "button sound", s, "a beep at each press")
                Setting.BUTTON_VIBRATION -> SwitchRow(state, "button vibration", s, "a buzz at each press")
                else -> Unit
            }
        }
    }
}

/** On the page of a watch that does not stay connected. */
@Composable
fun LinkRow(state: WatchUiState) = OneOfRow(
    state, "connection", Setting.LINK_MINUTES, listOf(3, 5, 10).map { it to "$it min" }, note = "how long it lasts unused",
)

@Composable
fun WorkoutSettings(state: WatchUiState, onBack: () -> Unit) {
    WhenConnected(state) { readUntilTold(state, WORKOUT) }
    val last by remember { Watch.runScreen }.collectAsState(initial = null)
    var alerts by rememberSaveable { mutableStateOf(false) }
    if (alerts) return AlertSettings(state) { alerts = false }
    var month by rememberSaveable { mutableStateOf(false) }
    if (month) return MonthlyGoals(state) { month = false }
    ModuleScaffold("runs › settings", onBack, besideBack = { SettingsNote(state, WORKOUT) }) {
        FaceSettings(state, first = last ?: return@ModuleScaffold)
        val states = ALERTS.map { it.label to state.setting(it.state) }
        ValueRow("alerts", if (states.any { it.second == null }) null else alertsText(states), note = "the watch tells you at a set time or calories") { alerts = true }
        val goals = monthText(state.setting(Setting.MONTH_DISTANCE), state.setting(Setting.MONTH_TIME), state.units.miles)
        ValueRow("monthly goals", goals, note = "how far and how long") { month = true }
        SwitchRow(state, "auto lap", Setting.AUTO_LAP, note = "the watch records a lap time at each distance")
        ValueBelow(state, state.setting(Setting.AUTO_LAP) == 1, "every", Setting.LAP_DISTANCE, lapInput(state.units.miles), "auto lap", "a lap time every")
        ChoiceRow(state, "lap screen", Setting.LAP_SCREEN, off = "split time", on = "distance", note = "below the lap time")
        SwitchRow(state, "auto pause", Setting.AUTO_PAUSE, note = "the time stops whenever you stop running")
        PathRow()
    }
}

/** The screens the watch shows during a run, one at a time, beginning with the [first]. The watch does not say which it shows. */
@Composable
private fun FaceSettings(state: WatchUiState, first: Int) {
    val screens = Setting.FACES.chunked(PLACES)
    val pager = rememberPagerState(first.coerceIn(screens.indices)) { screens.size }
    val scope = rememberCoroutineScope()
    var open by rememberSaveable { mutableStateOf<Int?>(null) }
    LaunchedEffect(pager.settledPage) { Watch.setRunScreen(pager.settledPage) }
    HorizontalPager(pager) { page ->
        val items = screens[page].map { state.setting(it) }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            RunFace(items, state.units, Modifier.width(290.dp), open) { n -> if (items[n] != null) open = if (open == n) null else n }
        }
    }
    Spacer(Modifier.height(20.dp))
    OptionRow("screen", screens.indices.map { "${it + 1}" }, pager.targetPage, note = "tap an item in the picture above to change it") { scope.launch { pager.animateScrollToPage(it) } }
    // Stays open after a choice, to see it in the picture and try another.
    AnimatedVisibility(open != null) {
        val place = remember { mutableIntStateOf(0) }
        open?.let { place.intValue = it } // still there while closing
        val s = screens[pager.targetPage][place.intValue]
        FaceItems(state.setting(s)) { change(state, s) { _ -> it } }
    }
}

/** What the watch can tell its wearer during a run. */
@Composable
private fun AlertSettings(state: WatchUiState, onBack: () -> Unit) {
    WhenConnected(state) { readUntilTold(state, ALERT_SETTINGS) }
    ModuleScaffold("runs › settings › alerts", onBack, besideBack = { SettingsNote(state, ALERT_SETTINGS, "the watch beeps or vibrates during a run") }) {
        ALERTS.forEach { a ->
            val on = state.setting(a.state)
            val calories = a.after == Setting.CALORIES_AFTER
            if (on == null) {
                ValueRow(a.label, null, a.note) {}
            } else {
                OptionRow(a.label, ALERT_STATES.map { it.second }, ALERT_STATES.indexOfFirst { it.first == on }, note = a.note) { chosen ->
                    change(state, a.state) { ALERT_STATES[chosen].first }
                }
                val word = if (on == ALERT_REPEAT) "every" else "at"
                val note = if (on == ALERT_REPEAT) "repeating, every" else "once, at"
                ValueBelow(state, on != 0, word, a.after, if (calories) energyInput(state.units.kJ) else ALERT_TIME, a.label, note)
            }
        }
    }
}

@Composable
private fun MonthlyGoals(state: WatchUiState, onBack: () -> Unit) {
    WhenConnected(state) { readUntilTold(state, MONTH) }
    ModuleScaffold("runs › settings › monthly goals", onBack, besideBack = { SettingsNote(state, MONTH) }) {
        PickRow(state, "distance", Setting.MONTH_DISTANCE, monthDistanceInput(state.units.miles), "how far you want to run in a month")
        PickRow(state, "time", Setting.MONTH_TIME, MONTH_HOURS, "how long you want to run in a month")
        ChoiceRow(state, "on the watch", Setting.MONTH_SHOWN, off = "distance", on = "time", note = "the goal its screen shows")
    }
}

/** Not left waiting for a watch out of range: the watch converts height and weight with them. */
@Composable
fun UnitSettings(state: WatchUiState, onBack: () -> Unit) {
    val runner = Watch.runner(state.id)
    val scope = rememberCoroutineScope()
    val watchBusy by runner.watchBusy.collectAsState()
    var asked by remember { mutableStateOf(false) }
    var going by remember { mutableIntStateOf(0) }
    val wanted = remember { mutableStateMapOf<String, Boolean>() } // shown until the watch has answered
    var outcome by remember { mutableStateOf<Message?>(null) }
    val waiting = UNITS.any { it in state.pending.settings }
    WhenConnected(state) {
        runner.syncProfile()
        asked = true
        readUntilTold(state, UNITS)
    }
    // Several may be under way: the runner sends one after the other, and each changes only its own unit.
    fun switch(label: String, to: Boolean, change: (Profile) -> Profile) {
        if (going == 0) outcome = null
        going++
        wanted[label] = to
        scope.launch {
            val new = unitOutcome(runner.changeUnits(change), watchBusy)
            if (outcome?.sign != Sign.Failed) outcome = new
            going--
            if (going == 0) wanted.clear()
        }
    }
    LaunchedEffect(outcome, going, watchBusy, waiting) {
        if (outcome == null || going > 0) return@LaunchedEffect
        if (outcome == LEAVE_FIRST && watchBusy) return@LaunchedEffect
        if (outcome != LEAVE_FIRST && !waiting) delay(MESSAGE_MS)
        outcome = null
    }
    val p = state.snapshot.profile?.takeIf { state.connected && it.given }

    @Composable
    fun profileRow(label: String, note: String, on: Boolean?, offText: String, onText: String, to: (Profile, Boolean) -> Profile) =
        if (on == null) ValueRow(label, null, note) {} else OptionRow(label, listOf(offText, onText), if (wanted[label] ?: on) 1 else 0, note = note) { chosen -> switch(label, chosen == 1) { to(it, chosen == 1) } }

    val stored = messageFor(state, UNITS, askedJustNow(waiting))
    val message = unitMessage(going > 0, waiting, outcome, stored, state.connected, given = p != null, asked, state.model)
    ModuleScaffold("settings › units & time", onBack, besideBack = { Messages { message?.let { MessageLine(it) } } }) {
        SwitchRow(state, "24-hour time", Setting.HOUR_24, "13:00 instead of 1:00 pm")
        ChoiceRow(state, "distance", Setting.MILES, off = "km", on = "miles", enabled = state.connected, note = "how far you walk and run")
        profileRow("height", "yours, in the profile", p?.feet, "cm", "feet") { now, to -> now.withFeet(to) }
        profileRow("weight", "yours, in the profile", p?.pounds, "kg", "pounds") { now, to -> now.withPounds(to) }
        profileRow("calories", "what you burn", p?.joules, "kcal", "kJ") { now, to -> now.copy(joules = to) }
        ChoiceRow(state, "tide", Setting.TIDE_FEET, off = "cm", on = "feet", enabled = state.connected, note = "how high the water is")
    }
}

/** The daily goal, on the steps page. */
@Composable
fun GoalRow(state: WatchUiState) =
    PickRow(state, "goal", Setting.STEP_GOAL, STEPS_A_DAY, "steps a day")

@Composable
private fun messageFor(state: WatchUiState, page: List<Setting>, asked: Boolean = false): Message? {
    val notKept by Watch.runner(state.id).notKept.collectAsState()
    val busy by Watch.runner(state.id).watchBusy.collectAsState()
    LaunchedEffect(notKept) {
        if (page.none { it in notKept }) return@LaunchedEffect
        delay(MESSAGE_MS)
        Watch.runner(state.id).seenNotKept(page)
    }
    return settingMessage(
        waiting = page.any { it in state.pending.settings },
        connected = state.connected,
        notKept = page.any { it in notKept },
        known = page.all { state.setting(it) != null },
        busy = busy,
        model = state.model,
        asked = asked,
    )
}

/** Left of `back`, so that rows do not move when a message comes. [otherwise] while there is none. */
@Composable
fun RowScope.SettingsNote(state: WatchUiState, page: List<Setting>, otherwise: String = "") {
    val asked = askedJustNow(page.any { it in state.pending.settings })
    val message = messageFor(state, page, asked) ?: Message(otherwise)
    Messages { MessageLine(message) }
}

/** True from when something began [waiting] for the watch until a while after it got there. */
@Composable
fun askedJustNow(waiting: Boolean): Boolean {
    var asked by remember { mutableStateOf(false) }
    LaunchedEffect(waiting) {
        if (waiting) {
            asked = true
        } else if (asked) {
            delay(MESSAGE_MS)
            asked = false
        }
    }
    return asked
}

val GOAL = listOf(Setting.STEP_GOAL)

@Composable
private fun SwitchRow(state: WatchUiState, label: String, s: Setting, note: String? = null) {
    val value = state.setting(s)
    LineRow {
        RowLabel(label, note)
        if (value == null) Value("–", Ink.Dim) else PillSwitch(value != 0) { on -> change(state, s) { if (on) 1 else 0 } }
    }
}

@Composable
private fun ChoiceRow(state: WatchUiState, label: String, s: Setting, off: String, on: String, enabled: Boolean = true, note: String? = null) {
    val value = state.setting(s)?.takeIf { enabled }
    if (value == null) ValueRow(label, null, note) {} else OptionRow(label, listOf(off, on), if (value != 0) 1 else 0, note = note) { change(state, s) { _ -> it } }
}

/** For a value that is one of a few, each with its name. */
@Composable
private fun OneOfRow(state: WatchUiState, label: String, s: Setting, values: List<Pair<Int, String>>, note: String) {
    val value = state.setting(s) ?: return ValueRow(label, null, note) {}
    OptionRow(label, values.map { it.second }, values.indexOfFirst { it.first == value }, note = note) { chosen -> change(state, s) { values[chosen].first } }
}

/** Tapping it opens a page. */
@Composable
fun ValueRow(label: String, value: String?, note: String? = null, onClick: () -> Unit) {
    LineRow(onClick = onClick.takeIf { value != null }) {
        RowLabel(label, note)
        Value(value ?: "–", if (value == null) Ink.Dim else Ink.Primary)
        if (value != null) OpensPage()
    }
}

/** Sent once it is set in the panel. */
private fun set(state: WatchUiState, s: Setting, value: Int) {
    Watch.act { Watch.runner(state.id).changeSetting(s) { value } }
}

@Composable
private fun PickRow(state: WatchUiState, label: String, s: Setting, input: ValueInput, note: String) =
    PickedRow(label, note, state.setting(s), input) { set(state, s, it) }

/** The value that belongs to the row above, while that is on: no line between them. [title] and [note] are for its panel. */
@Composable
private fun ColumnScope.ValueBelow(state: WatchUiState, on: Boolean, word: String, s: Setting, input: ValueInput, title: String, note: String) =
    AnimatedVisibility(on) {
        val value = state.setting(s)
        var open by rememberSaveable { mutableStateOf(false) }
        Row(
            Modifier.fillMaxWidth().clickable(enabled = value != null) { open = true }.padding(top = 4.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(word, fontSize = 18.sp, color = Ink.Secondary, modifier = Modifier.weight(1f))
            PickedValue(value, input)
        }
        if (open && value != null) ValueSheet(title, note, value, input, onSet = { set(state, s, it) }) { open = false }
    }

@Composable
fun Value(text: String, color: Color) = Text(text, fontSize = 20.sp, color = color)
