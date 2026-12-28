package com.kotaksempit.laras.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kotaksempit.laras.BuildConfig
import com.kotaksempit.laras.R
import com.kotaksempit.laras.Watch
import java.time.Instant
import java.time.ZoneId

/** The app and the phone it is on, and the licenses of what it is made of. [watches] by name. */
@Composable
fun AboutScreen(watches: List<String>, onBack: () -> Unit) {
    val context = LocalContext.current
    var texts by rememberSaveable { mutableStateOf(false) }
    if (texts) return LicenseTexts { texts = false }

    val app = stringResource(R.string.app_name)
    val rows = remember(watches) {
        val updated = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        aboutRows(
            BuildConfig.VERSION_NAME, Instant.ofEpochMilli(updated).atZone(ZoneId.systemDefault()).toLocalDate(),
            Build.VERSION.RELEASE, Build.VERSION.SDK_INT, Build.MANUFACTURER, Build.MODEL, watches,
        )
    }
    ModuleScaffold("settings › about", onBack) {
        rows.forEach { (label, value) ->
            LineRow {
                RowLabel(label)
                Spacer(Modifier.width(16.dp))
                Text(value, fontSize = 16.sp, color = Ink.Secondary)
            }
        }
        Watch.updates?.let { updates ->
            val state by updates.state.collectAsState()
            LineRow(onClick = updates::check) { RowLabel("check for updates", updateNote(state)) }
            UpdateSheet(updates)
        }
        LineRow(onClick = {
            // Android shows by itself that something was copied.
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(app, aboutText(app, rows)))
        }) { RowLabel("copy info", "to send along when something is wrong") }
        HorizontalDivider(color = Ink.Divider)
        Spacer(Modifier.height(24.dp))
        Hint("licenses", Ink.Strong)
        LICENSES.forEach {
            Spacer(Modifier.height(10.dp))
            Hint(it, Ink.Secondary)
        }
        Spacer(Modifier.height(20.dp))
        LineRow(onClick = { texts = true }) {
            RowLabel("full license texts")
            OpensPage()
        }
    }
}

@Composable
private fun LicenseTexts(onBack: () -> Unit) {
    val context: Context = LocalContext.current
    val texts = remember { LICENSE_FILES.map { file -> context.assets.open(file).reader().use { reflow(it.readText()) } } }
    ModuleScaffold("settings › about › license texts", onBack) {
        texts.forEachIndexed { i, text ->
            if (i > 0) {
                Spacer(Modifier.height(24.dp))
                HorizontalDivider(color = Ink.Divider)
                Spacer(Modifier.height(24.dp))
            }
            Hint(text, Ink.Secondary)
        }
    }
}
