package com.kotaksempit.laras.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.ble.PacketLog
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val logTime = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault())

@Composable
fun DebugScreen(state: WatchUiState, onBack: () -> Unit) {
    val packets by PacketLog.entries.collectAsState()
    val lines = state.log.map { "${logTime.format(Instant.ofEpochMilli(it.epochMs))} r${it.reason} ${it.result}" } +
        listOf("— packets —") + packets
    val list = rememberLazyListState()
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) list.scrollToItem(lines.lastIndex) }
    ModuleScaffold("debug", onBack, scroll = false) {
        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(max = 560.dp), state = list) {
            items(lines) { Text(it, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Ink.Secondary) }
        }
    }
}
