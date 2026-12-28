package com.kotaksempit.laras.ui

import android.companion.CompanionDeviceManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.ble.PacketLog
import com.kotaksempit.laras.protocol.Setting
import com.kotaksempit.laras.service.PhoneListener
import com.kotaksempit.laras.service.mayReadNotifications

private val SCRIPTS = listOf(Setting.CJK_1, Setting.CJK_2, Setting.CJK_3, Setting.CJK_4)
private val LETTERS = listOf(Setting.ARABIC) + SCRIPTS
private val SOUND = listOf(Setting.SOUND, Setting.SOUND_FOR)
private val VIBRATION = listOf(Setting.VIBRATION, Setting.VIBRATION_FOR)
private val NOTIFICATIONS = listOf(Setting.MESSAGES) + SOUND + VIBRATION

private const val HIDDEN_IN_RUNS = 2

private enum class CallsPage { Apps, Letters }

/** What the phone sends, the same for all watches. The letters are set on them, here through [state]. */
@Composable
fun CallsAndApps(state: WatchUiState, onBack: () -> Unit) {
    WhenConnected(state) { readUntilTold(state, LETTERS) }
    var page by rememberSaveable { mutableStateOf<CallsPage?>(null) }
    val close = { page = null }
    when (page) {
        CallsPage.Apps -> return NotificationApps(close)
        CallsPage.Letters -> return LetterSettings(state, close)
        null -> Unit
    }
    val rules by remember { Watch.messageRules }.collectAsState(initial = null)
    ModuleScaffold("settings › calls & apps", onBack, besideBack = { SettingsNote(state, LETTERS, "for watches with notifications on") }) {
        LineRow {
            RowLabel("calls", "who is calling, until you answer or hang up")
            rules?.let { r -> PillSwitch(r.calls) { want -> Watch.act { Watch.setMessageRules { it.copy(calls = want) } } } }
        }
        ValueRow("apps", rules?.let(::appsText), "which ones may send something") { page = CallsPage.Apps }
        LineRow(onClick = { page = CallsPage.Letters }) {
            RowLabel("letters", "arabic and chinese characters")
            OpensPage()
        }
    }
}

@Composable
fun NotificationSettings(state: WatchUiState, onBack: () -> Unit) {
    WhenConnected(state) { readUntilTold(state, NOTIFICATIONS) }
    var alerts by rememberSaveable { mutableStateOf(false) }
    if (alerts) return AlertingSettings(state) { alerts = false }
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(mayReadNotifications(context)) }
    var asked by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        allowed = mayReadNotifications(context) // the owner may come back from Android's question
        onPauseOrDispose {}
    }
    val runner = Watch.runner(state.id)
    val there by remember(runner) { runner.messagesOn }.collectAsState(initial = 0)
    val leaving by remember(runner) { runner.messagesLeaving }.collectAsState(initial = 0)
    val taken = state.setting(Setting.MESSAGES)
    val on = allowed && taken != null && taken != 0
    val note = when {
        taken != null && taken != 0 && !allowed -> "android has to allow it first"
        leaving > 0 && !state.connected -> "cleared once the watch is in range"
        else -> "read on the phone, gone from the watch"
    }
    ModuleScaffold("settings › ${state.name} › notifications", onBack, besideBack = { SettingsNote(state, NOTIFICATIONS, note) }) {
        LineRow {
            RowLabel("phone notifications", "those chosen under calls & apps")
            if (taken == null) {
                Value("–", Ink.Dim)
            } else {
                PillSwitch(on) { want ->
                    if (want && !allowed) {
                        asked = true
                        askToReadNotifications(context)
                    }
                    if (want != (taken != 0)) change(state, Setting.MESSAGES) { if (want) 1 else 0 }
                }
            }
        }
        if (asked && !allowed) MaybeBlocked(context)
        AnimatedVisibility(on) {
            OptionRow("during a run", listOf("show", "hide"), if (taken == HIDDEN_IN_RUNS) 1 else 0, note = "while the watch times a run") { chosen ->
                change(state, Setting.MESSAGES) { if (chosen == 1) HIDDEN_IN_RUNS else 1 }
            }
        }
        ValueRow("sound & vibration", alertingText(state.alerting(SOUND), state.alerting(VIBRATION)), "for messages, alarms and runs") { alerts = true }
        val clear: () -> Unit = { Watch.act { runner.clearMessages() } }
        LineRow(onClick = clear.takeIf { there > 0 }) {
            RowLabel("clear the watch", "the phone keeps them")
            Value(onWatchText(there, leaving), if (there > 0) Ink.Primary else Ink.Dim)
        }
    }
}

/** Android's own question. The simple one is for apps that belong to a watch. */
private fun askToReadNotifications(context: Context) {
    val listener = ComponentName(context, PhoneListener::class.java)
    try {
        context.getSystemService(CompanionDeviceManager::class.java).requestNotificationAccess(listener)
    } catch (e: RuntimeException) {
        PacketLog.note("notifications: not asked, ${e.javaClass.simpleName}")
        try {
            context.startActivity(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listener.flattenToString()),
            )
        } catch (_: ActivityNotFoundException) {
            PacketLog.note("notifications: no page to allow it")
        }
    }
}

/**
 * Android refuses this to an app from a downloaded file until its owner lifts that, and does not say how. An app cannot
 * find out whether that is why, so this is for everyone who was asked and has not allowed it.
 */
@Composable
private fun MaybeBlocked(context: Context) {
    Hint(
        "if android denied access: it does that to apps that are not from a store. in its settings, tap the three dots " +
            "at the top right, then \"allow restricted settings\". then turn this on again.",
    )
    TextAction("open settings", Tone.Secondary, size = 16) {
        runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) }
            .onFailure { PacketLog.note("notifications: no settings, ${it.javaClass.simpleName}") }
    }
    Spacer(Modifier.height(14.dp))
}

private fun WatchUiState.alerting(settings: List<Setting>): Alerting? =
    Alerting(setting(settings[0]) ?: return null, setting(settings[1]) ?: return null)

private val COLUMN = 56.dp
private val BETWEEN = 12.dp

/** For which of the watch's alerts it beeps, and for which it vibrates. */
@Composable
private fun AlertingSettings(state: WatchUiState, onBack: () -> Unit) {
    val both = SOUND + VIBRATION
    WhenConnected(state) { readUntilTold(state, both) }

    fun change(settings: List<Setting>, to: (Alerting) -> Alerting) = changeTogether(state, settings) { held ->
        val new = to(Alerting(held.getValue(settings[0]), held.getValue(settings[1])))
        mapOf(settings[0] to new.mode, settings[1] to new.bits)
    }

    @Composable
    fun row(label: String, note: String?, line: Boolean, isOn: (Alerting) -> Boolean, to: (Alerting, Boolean) -> Alerting) = LineRow(line = line) {
        RowLabel(label, note)
        listOf(SOUND, VIBRATION).forEachIndexed { i, settings ->
            if (i > 0) Spacer(Modifier.width(BETWEEN))
            Box(Modifier.width(COLUMN), contentAlignment = Alignment.Center) {
                val now = state.alerting(settings)
                if (now == null) Value("–", Ink.Dim) else PillSwitch(isOn(now)) { on -> change(settings) { to(it, on) } }
            }
        }
    }

    ModuleScaffold("settings › ${state.name} › notifications › sound & vibration", onBack, besideBack = { SettingsNote(state, both) }) {
        Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.weight(1f))
            listOf("sound", "vibration").forEachIndexed { i, word ->
                if (i > 0) Spacer(Modifier.width(BETWEEN))
                Text(word, fontSize = 13.sp, color = Ink.Secondary, textAlign = TextAlign.Center, maxLines = 1, softWrap = false, modifier = Modifier.width(COLUMN))
            }
        }
        row("everything", null, line = false, { it.all }) { a, on -> a.withAll(on) }
        AlertKind.entries.forEach { kind -> row(kind.label, kind.note, line = true, { it.isOn(kind) }) { a, on -> a.with(kind, on) } }
    }
}

@Composable
private fun LetterSettings(state: WatchUiState, onBack: () -> Unit) {
    WhenConnected(state) { readUntilTold(state, LETTERS) }
    ModuleScaffold("settings › calls & apps › letters", onBack, besideBack = { SettingsNote(state, LETTERS, "for the text of messages on the watch") }) {
        val arabic = state.setting(Setting.ARABIC)
        if (arabic == null) {
            ValueRow("arabic", null, "where a line begins") {}
        } else {
            OptionRow("arabic", listOf("right", "left"), (arabic - 1).takeIf { it >= 0 }, note = "where a line begins") { chosen ->
                change(state, Setting.ARABIC) { chosen + 1 }
            }
        }
        val first = state.setting(Setting.CJK_1)
        if (first == null) {
            ValueRow("chinese", null, "preferred shapes") {}
        } else {
            OptionRow("chinese", listOf("简", "繁", "日", "한"), first, note = "preferred shapes") { chosen ->
                changeTogether(state, SCRIPTS) { held -> SCRIPTS.zip(scriptOrder(SCRIPTS.map(held::getValue), chosen)).toMap() }
            }
        }
    }
}
