package com.kotaksempit.laras.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.protocol.BodyUnits
import com.kotaksempit.laras.protocol.Profile
import com.kotaksempit.laras.protocol.Setting
import com.kotaksempit.laras.protocol.edited
import com.kotaksempit.laras.protocol.given
import com.kotaksempit.laras.protocol.personOf
import com.kotaksempit.laras.protocol.units
import com.kotaksempit.laras.protocol.with
import java.time.LocalDate

private val ASKED = listOf(Setting.HOUR_24, Setting.STEP_GOAL)

/** Asked once, after the first watch that uses it was paired: filled in with what that watch has. Going back leaves it at that. */
@Composable
fun AboutYouScreen(state: WatchUiState) {
    val leave = { Watch.act { Watch.askedAbout() }.let {} }
    BackHandler(onBack = leave)
    WhenConnected(state) {
        Watch.runner(state.id).syncProfile()
        readUntilTold(state, ASKED)
    }
    val read = state.snapshot.profile
    if (read != null) return AboutForm(state, remember(state.id) { read })
    AboutPage(aboutNote(state.name, given = null), bottom = {
        Messages { MessageLine(awayMessage(state) ?: Message("reading…", Sign.Going)) }
        Box(Modifier.alignByBaseline()) { TextAction("later", Tone.Dim, onClick = leave) }
    }) {}
}

/** [held] is what the watch had when the page opened. */
@Composable
private fun AboutForm(state: WatchUiState, held: Profile) {
    val before = held.feet.takeIf { it == held.pounds } // null: some of each
    var imperial by remember { mutableStateOf(before) }
    var draft by remember { mutableStateOf(profileDraft(held)) } // not saveable, like the profile page
    var switched by remember { mutableStateOf<Switched?>(null) }
    var hour24 by remember { mutableStateOf<Int?>(null) } // null: as on the watch
    var goal by remember { mutableStateOf<Int?>(null) }
    val from = held.with(imperial?.let { BodyUnits(feet = it, pounds = it, held.joules) } ?: held.units)
    val profile = parseProfile(draft, from, LocalDate.now())
    val message = profileMessage(leaving = false, valid = profile != null, held.given, changed = true, stored = null)

    fun switchTo(to: Boolean) {
        if (to == imperial) return
        if (imperial == null) {
            draft = profileDraft((profile ?: held).with(BodyUnits(to, to, held.joules)))
        } else {
            switched = Switched(draft, switched, toImperial = to).also { draft = it.draft }
        }
        imperial = to
    }

    AboutPage(aboutNote(state.name, held.given), bottom = {
        WordAndMessage("done", message, Tone.Primary, enabled = profile != null) {
            if (profile == null) return@WordAndMessage
            val units = profile.units.takeIf { it != held.units }
            val miles = if (imperial == true) 1 else 0
            val settings = listOfNotNull(
                hour24?.let { Setting.HOUR_24 to it }, goal?.let { Setting.STEP_GOAL to it },
                if (units == null) null else Setting.MILES to miles, if (units == null) null else Setting.TIDE_FEET to miles,
            ).toMap()
            Watch.act { Watch.tell(state.id, units, settings) { it?.edited(from, profile) ?: personOf(profile) } }
        }
    }) {
        OptionRow("units", listOf("metric", "imperial"), imperial?.let { if (it) 1 else 0 }) { switchTo(it == 1) }
        HorizontalDivider(color = Ink.Divider)
        Spacer(Modifier.height(16.dp))
        ProfileFields(draft, from.feet, from.pounds) { draft = it }
        val h24 = hour24 ?: state.setting(Setting.HOUR_24)
        LineRow {
            RowLabel("24-hour time", "13:00 instead of 1:00 pm")
            if (h24 == null) Text("–", fontSize = 20.sp, color = Ink.Dim) else PillSwitch(h24 != 0) { hour24 = if (it) 1 else 0 }
        }
        PickedRow("goal", "steps a day", goal ?: state.setting(Setting.STEP_GOAL), STEPS_A_DAY) { goal = it }
    }
}

@Composable
private fun AboutPage(note: String, bottom: @Composable RowScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(start = 22.dp, end = 22.dp, top = 24.dp, bottom = 32.dp)) {
        Text("about you", color = Ink.Strong, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Column(Modifier.weight(1f).padding(top = 12.dp).scrollsWithFade()) {
            Hint(note)
            Hint("it works out distance and calories with this")
            Spacer(Modifier.height(20.dp))
            content()
        }
        Row(Modifier.fillMaxWidth().padding(top = 14.dp), content = bottom)
    }
