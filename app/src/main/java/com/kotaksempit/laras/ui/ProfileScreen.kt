package com.kotaksempit.laras.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.protocol.Person
import com.kotaksempit.laras.protocol.Profile
import com.kotaksempit.laras.protocol.given
import com.kotaksempit.laras.protocol.on
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalDate

/** A watch without a profile. */
val NOTHING = Profile(
    female = false, rightWrist = false, feet = false, pounds = false, joules = false, height = 0, weight = 0, year = 0, month = 0, day = 0,
)

private class Stored(val person: Person?)

/** The wearer's data, the same for all watches; shown in the units of this one. */
@Composable
fun ProfileScreen(state: WatchUiState, onBack: () -> Unit) {
    val runner = Watch.runner(state.id)
    val person = (remember { Watch.person.map { Stored(it) } }.collectAsState(initial = null).value ?: return).person
    val onWatch = state.snapshot.profile
    val stored = (onWatch ?: NOTHING).let { units -> person?.on(units) ?: NOTHING.copy(feet = units.feet, pounds = units.pounds) }
    val scope = rememberCoroutineScope()
    val editor = remember { ProfileEditor(stored) }
    LaunchedEffect(stored) { editor.show(stored) }
    WhenConnected(state) { runner.syncProfile() }
    val notKept by runner.profileNotKept.collectAsState()
    val busy by runner.watchBusy.collectAsState()

    val h = editor.held
    val d = editor.draft
    val valid = parseProfile(d, h, LocalDate.now()) != null
    val edit = editor::edit

    val waiting = person != null && !notKept && (onWatch == null || onWatch != person.on(onWatch))
    val sent = if (person == null) null else settingMessage(waiting, state.connected, notKept, known = true, busy, state.model, askedJustNow(waiting))
    val message = profileMessage(editor.leaving, valid, h.given, editor.changed, sent)

    ModuleScaffold("settings › profile", onBack = { if (editor.back()) onBack() }, besideBack = {
        val ready = editor.changed && valid
        if (editor.leaving) {
            LeavingMessage(editor::stay)
        } else {
            WordAndMessage("save", message, if (ready) Tone.Primary else Tone.Dim, enabled = ready) {
                scope.launch { editor.save(LocalDate.now()) { change -> Watch.changePerson(editor.held, change) } }
            }
        }
    }) {
        ProfileFields(d, h.feet, h.pounds, edit)
    }
}

/** The fields of [d], in the given units. */
@Composable
fun ProfileFields(d: ProfileDraft, feet: Boolean, pounds: Boolean, edit: (ProfileDraft) -> Unit) {
    Row {
        if (feet) {
            Digits(d.height, "feet", 1) { edit(d.copy(height = it)) }
            Digits(d.inches, "inches", 2) { edit(d.copy(inches = it)) }
        } else {
            Digits(d.height, "height, cm", 3) { edit(d.copy(height = it)) }
        }
        Digits(d.weight, if (pounds) "weight, lb" else "weight, kg", 3) { edit(d.copy(weight = it)) }
    }
    Spacer(Modifier.height(16.dp))
    Row {
        Digits(d.day, "born, day", 2) { edit(d.copy(day = it)) }
        Digits(d.month, "month", 2) { edit(d.copy(month = it)) }
        Digits(d.year, "year", 4, ImeAction.Done) { edit(d.copy(year = it)) }
    }
    Spacer(Modifier.height(20.dp))
    OptionRow("wrist", listOf("left", "right"), if (d.rightWrist) 1 else 0, note = "where you wear the watch") { edit(d.copy(rightWrist = it == 1)) }
    OptionRow("sex", listOf("male", "female"), if (d.female) 1 else 0) { edit(d.copy(female = it == 1)) }
}

@Composable
private fun Digits(value: String, label: String, most: Int, action: ImeAction = ImeAction.Next, onChange: (String) -> Unit) {
    Column(Modifier.width(92.dp)) {
        LineField(value, "0", 32, KeyboardType.Number, action) { text -> onChange(text.filter { it in '0'..'9' }.take(most)) }
        Hint(label)
    }
    Spacer(Modifier.width(18.dp))
}
