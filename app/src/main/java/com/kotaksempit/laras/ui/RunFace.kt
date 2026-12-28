package com.kotaksempit.laras.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kotaksempit.laras.R

/** What a place on a run screen looks like, with a made-up value; [small] is how the two small places write it. */
data class FaceExample(val label: String, val value: String, val unit: String, val small: String = value)

/** Written as on the watch; only miles and kJ have not been seen. */
fun faceExample(item: Int?, units: Units): FaceExample {
    val distance = distanceUnit(units.miles)
    return when (item) {
        null -> FaceExample("", "–", "")
        0 -> FaceExample("SPLIT TIME", "1:00'25", "", small = "1:00'25\"")
        1 -> FaceExample("DISTANCE", "3.45", distance)
        2 -> FaceExample("PACE", "05'31\"", "/$distance")
        3 -> FaceExample("LAP TIME", "0:12'53", "", small = "0:12'53\"")
        4 -> FaceExample("LAP DISTANCE", "2.07", distance)
        5 -> FaceExample("LAP PACE", "06'23\"", "/$distance")
        6 -> FaceExample("AVG.PACE", "05'48\"", "/$distance")
        7 -> FaceExample("SPEED", "10.9", "$distance/h")
        8 -> FaceExample("AVG.SPEED", "10.3", "$distance/h")
        9 -> if (units.kJ) FaceExample("CALORIES", "1075", "kJ") else FaceExample("CALORIES", "257", "kcal")
        0x12 -> FaceExample("TIME", "10:58 36", "")
        0x13 -> FaceExample("DATE", "12.24", "")
        else -> FaceExample("OTHER", "–", "")
    }
}

/** The names of the places on a run screen, from top to bottom. */
val PLACE_NAMES = listOf("top", "middle", "bottom")

private val LABEL = Color(0xFFAAAAAA)

// Free fonts that look like the watch's; their licences are in assets/fonts.
private val DIGITS = FontFamily(Font(R.font.quantico_bold, FontWeight.Bold))
private const val TALLER = 1.3f // the watch's large digits are this much taller than the font's
private val LETTERS = FontFamily(Font(R.font.share_tech_mono, FontWeight.Normal))

// The picture is drawn on a grid of this size.
private const val WIDE = 200f
private const val HIGH = 130f

/** How high the part to tap is for each place. */
private val TAP_HEIGHTS = listOf(58f, 34f, 38f)

/** A run screen as the watch shows it, without the Bluetooth sign and time at its top: a large item and two small ones. The [open] place is green. */
@Composable
fun RunFace(items: List<Int?>, units: Units, modifier: Modifier = Modifier, open: Int? = null, onTap: ((Int) -> Unit)? = null) {
    val measurer = rememberTextMeasurer()
    val (top, middle, bottom) = items.map { faceExample(it, units) }
    Box(modifier.aspectRatio(WIDE / HIGH)) {
        Canvas(Modifier.fillMaxSize()) {
            val k = size.width / WIDE
            fun measure(text: String, high: Float, color: Color, font: FontFamily) = measurer.measure(
                text, TextStyle(color = color, fontSize = (high * k).toSp(), fontFamily = font, fontWeight = if (font == DIGITS) FontWeight.Bold else FontWeight.Normal), softWrap = false, maxLines = 1,
            )
            // [at] is the left edge, the centre or the right edge of the text, for an [align] of 0, 0.5 or 1. Returns how wide it is.
            fun write(text: String, at: Float, baseline: Float, high: Float, align: Float, color: Color = LABEL, font: FontFamily = LETTERS, taller: Float = 1f): Float {
                if (text.isEmpty()) return 0f
                // The mark for seconds hangs out, the digits are in line.
                val wide = measure(text.removeSuffix("\""), high, color, font).size.width
                val laid = measure(text, high, color, font)
                scale(1f, taller, pivot = Offset(0f, baseline * k)) {
                    drawText(laid, topLeft = Offset(at * k - wide * align, baseline * k - laid.firstBaseline))
                }
                return laid.size.width / k
            }
            fun line(color: Color, wide: Float, vararg points: Pair<Float, Float>) = points.toList().zipWithNext { (x1, y1), (x2, y2) ->
                drawLine(color, Offset(x1 * k, y1 * k), Offset(x2 * k, y2 * k), wide * k)
            }
            fun small(place: Int) = if (place == open) Ink.Live else LABEL
            fun large(place: Int) = if (place == open) Ink.Live else Ink.Primary
            // The top item has a bracket around it, with its name and unit in the line.
            val name = write(top.label, 30f, 13f, 11.5f, 0f, small(0))
            val unit = write(top.unit, 176f, 13f, 11.5f, 1f, small(0))
            line(small(0), 0.9f, 14f to 12.5f, 14f to 9f, 26f to 9f)
            if (unit == 0f) {
                line(small(0), 0.9f, 34f + name to 9f, 186f to 9f, 186f to 12.5f)
            } else {
                line(small(0), 0.9f, 34f + name to 9f, 172f - unit to 9f)
                line(small(0), 0.9f, 179f to 9f, 186f to 9f, 186f to 12.5f)
            }
            write(top.value, 100f, 53f, 38f, 0.5f, large(0), DIGITS, TALLER)
            listOf(middle to 70f, bottom to 104f).forEachIndexed { i, (place, y) ->
                write(place.label, 28f, y, 11.5f, 0f, small(i + 1))
                write(place.unit, 168f, y, 11.5f, 1f, small(i + 1))
                write(place.small, 156f, y + 18f, 20f, 1f, large(i + 1), DIGITS)
            }
        }
        if (onTap != null) {
            Column(Modifier.fillMaxSize()) {
                TAP_HEIGHTS.forEachIndexed { n, high ->
                    val text = "${PLACE_NAMES[n]}, ${items[n]?.let(::faceItem) ?: "not known"}"
                    Box(Modifier.fillMaxWidth().weight(high).clickableNoRipple { onTap(n) }.semantics { contentDescription = text })
                }
            }
        }
    }
}

/** Everything a place can show, in two columns; the [chosen] item is bold. */
@Composable
fun FaceItems(chosen: Int?, onChoose: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, bottom = 10.dp)) {
        FACE_ITEMS.entries.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth()) {
                pair.forEach { (item, name) ->
                    val on = item == chosen
                    Box(Modifier.weight(1f).selectable(on, role = Role.RadioButton) { if (!on) onChoose(item) }.padding(vertical = 8.dp)) {
                        Text(
                            name, fontSize = 18.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                            color = if (on) Ink.Primary else Ink.Secondary,
                        )
                    }
                }
            }
        }
    }
}
