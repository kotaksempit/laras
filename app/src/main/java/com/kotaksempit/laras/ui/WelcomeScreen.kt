package com.kotaksempit.laras.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.kotaksempit.laras.R
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.protocol.WatchModel

/** The first page of a fresh install, until [Watch.welcomed]. */
@Composable
fun WelcomeScreen() {
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(start = 22.dp, end = 22.dp, top = 24.dp, bottom = 32.dp)) {
        Image(painterResource(R.drawable.logo), contentDescription = null, colorFilter = ColorFilter.tint(Ink.Muted))
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 12.dp), contentAlignment = Alignment.BottomStart) {
            Column(Modifier.fillMaxWidth().scrollsWithFade()) {
                BigName("Laras")
                Spacer(Modifier.height(8.dp))
                Text("/la.ras/  malay, from javanese", color = Ink.Muted, fontSize = 13.sp, lineHeight = 1.5.em)
                Text("harmony; things in tune with each other", color = Ink.Strong, fontSize = 15.sp, lineHeight = 1.5.em)
                Spacer(Modifier.height(18.dp))
                Text(
                    "a quiet companion for your g-shock.\ntime, alarms, steps and runs, in one place.\nno account, and your data stays on your phone.",
                    color = Ink.Secondary, fontSize = 15.sp, lineHeight = 1.5.em, // three lines on a narrow phone too
                )
                Spacer(Modifier.height(22.dp))
                WatchModel.entries.sortedByDescending { it.countsSteps }.forEach { LineRow { RowLabel("${it.displayName} series", modelDoes(it)) } }
                HorizontalDivider(color = Ink.Divider)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 14.dp)) {
            BottomWord("get started", Tone.Primary) { Watch.act { Watch.welcomed() } }
        }
    }
}
