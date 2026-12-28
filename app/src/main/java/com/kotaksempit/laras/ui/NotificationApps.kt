package com.kotaksempit.laras.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.sync.MessageRules
import java.text.Collator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

private val ICON = 30.dp

/** [lately] are those that sent something, the last one first. */
private class Apps(val lately: List<PhoneApp>, val others: List<PhoneApp>)

/** Which apps may send something to the watches. */
@Composable
fun NotificationApps(onBack: () -> Unit) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    val rules by remember { Watch.messageRules }.collectAsState(initial = null)
    // Once: rows must not move while the owner goes through them.
    val apps by produceState<Apps?>(null) {
        val sent = Watch.senders.first()
        val all = withContext(Dispatchers.IO) { phoneApps(context, sent.keys) }
        val (lately, others) = all.partition { it.id in sent }
        value = Apps(lately.sortedByDescending { sent[it.id] }, others)
    }

    @Composable
    fun RowScope.allWord(word: String, on: Boolean) {
        val already = rules?.let { it.apps == on && it.except.isEmpty() } != false
        BottomWord(word, if (already) Tone.Dim else Tone.Primary, enabled = !already) {
            Watch.act { Watch.setMessageRules { it.copy(apps = on, except = emptySet()) } }
        }
    }

    ModuleScaffold(
        "settings › calls & apps › apps", onBack, scroll = false,
        besideBack = {
            WordsThen {
                allWord("all on", true)
                allWord("all off", false)
            }
        },
    ) {
        SearchField(query) { query = it }
        val now = rules
        val found = apps
        val list = key(query) { rememberLazyListState() }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().fadesBelow(list.canScrollForward), state = list) {
            if (now == null || found == null) return@LazyColumn
            fun part(title: String, all: List<PhoneApp>) {
                val some = matching(all, query)
                if (some.isEmpty()) return
                item(title) { PartTitle(title) }
                items(some, key = { it.id }) { AppRow(it, now) }
            }
            part("sent something lately", found.lately)
            part(if (found.lately.isEmpty()) "all apps" else "all others", found.others)
        }
    }
}

@Composable
private fun AppRow(app: PhoneApp, rules: MessageRules) = LineRow {
    val context = LocalContext.current
    val side = with(LocalDensity.current) { ICON.roundToPx() }
    val icon by produceState<Bitmap?>(null, app.id) {
        value = withContext(Dispatchers.IO) { runCatching { context.packageManager.getApplicationIcon(app.id).toBitmap(side, side) }.getOrNull() }
    }
    Box(Modifier.size(ICON)) { icon?.let { Image(it.asImageBitmap(), contentDescription = null) } }
    Spacer(Modifier.width(12.dp))
    Text(app.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    Spacer(Modifier.width(12.dp))
    PillSwitch(rules.allows(app.id)) { on -> Watch.act { Watch.setMessageRules { it.with(app.id, on) } } }
}

/** Those the owner can open, and [also] these. By name. */
private fun phoneApps(context: Context, also: Set<String>): List<PhoneApp> {
    val pm = context.packageManager
    val opened = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.ResolveInfoFlags.of(0))
    val ids = opened.map { it.activityInfo.packageName }.toSet() + also - context.packageName
    val byName = Collator.getInstance()
    return ids.mapNotNull { id ->
        runCatching { PhoneApp(id, pm.getApplicationLabel(pm.getApplicationInfo(id, 0)).toString()) }.getOrNull() // may be gone since
    }.sortedWith { a, b -> byName.compare(a.name, b.name) }
}
