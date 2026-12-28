package com.kotaksempit.laras.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId

@Composable
fun CityRow(name: String, tag: String?, zone: ZoneId?, now: Instant, h24: Boolean, onClick: (() -> Unit)?) {
    val local = zone?.let { now.atZone(it) }
    val fraction = local?.let { it.toLocalTime().toSecondOfDay() / 86_400f } ?: 0f
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(color = Ink.Divider)
        Box(Modifier.fillMaxWidth()) {
            Box(Modifier.matchParentSize()) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(fraction)
                        .background(Brush.horizontalGradient(listOf(Ink.FillStart, Ink.FillEnd))),
                )
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .then(if (onClick != null) Modifier.clickableNoRipple(onClick) else Modifier)
                    .padding(horizontal = 10.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(name.lowercase(), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Hint(listOfNotNull(local?.let { gmtLabel(it.offset) }, tag?.let { "· $it" }).joinToString(" "))
                }
                Text(local?.let { alarmTime(it.hour, it.minute, h24).let { (time, half) -> withHalf(time, half) } } ?: AnnotatedString("--:--"), fontSize = 22.sp, fontWeight = FontWeight.Light)
            }
        }
    }
}
