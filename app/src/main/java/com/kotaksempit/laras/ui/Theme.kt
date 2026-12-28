package com.kotaksempit.laras.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.kotaksempit.laras.R

object Ink {
    val Background = Color.Black
    val Gray = Color(0xFF0E0E10)
    val GrayLight = Color(0xFF1D1D21)
    val Divider = Color(0xFF222226)
    val Dim = Color(0xFF4A4A50)
    val Secondary = Color(0xFF8A8A90)
    val Primary = Color(0xFFF2F2F2)
    val Strong = Color(0xFFDDDDDD)
    val Muted = Color(0xFF777777)
    val FillStart = Color(0xFF1B1B1F)
    val FillEnd = Color(0xFF34353B)
    val Live = Color(0xFF6FD08C)
    val LiveEdge = Color(0xFF2E5A3C)
    val Failed = Color(0xFFE5675C)
}

private fun urbanist(weight: Int) = Font(
    R.font.urbanist,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

val Urbanist = FontFamily(urbanist(300), urbanist(400), urbanist(600), urbanist(700))

/** For what Android draws itself, such as the fields of a time: the app's font, and light for big numbers. */
private val Letters = Typography().run {
    fun TextStyle.ours(weight: FontWeight? = fontWeight) = copy(fontFamily = Urbanist, fontWeight = weight)
    Typography(
        displayLarge.ours(FontWeight.Light), displayMedium.ours(FontWeight.Light), displaySmall.ours(FontWeight.Light),
        headlineLarge.ours(), headlineMedium.ours(), headlineSmall.ours(),
        titleLarge.ours(), titleMedium.ours(), titleSmall.ours(),
        bodyLarge.ours(), bodyMedium.ours(), bodySmall.ours(),
        labelLarge.ours(), labelMedium.ours(), labelSmall.ours(),
    )
}

/** Black, or [gray] with a soft light in the corner. */
@Composable
fun LarasTheme(gray: Boolean, content: @Composable () -> Unit) {
    val back = if (gray) Ink.Gray else Ink.Background
    MaterialTheme(
        colorScheme = darkColorScheme(
            background = back,
            surface = back,
            primary = Ink.Primary,
            onPrimary = Ink.Background,
            onSurface = Ink.Primary,
            onBackground = Ink.Primary,
            outline = Ink.Divider,
        ),
        typography = Letters,
    ) {
        CompositionLocalProvider(LocalTextStyle provides TextStyle(fontFamily = Urbanist, color = Ink.Primary)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(back)
                    .then(if (gray) Modifier.background(
                        Brush.radialGradient(
                            listOf(Ink.GrayLight, Color.Transparent),
                            center = androidx.compose.ui.geometry.Offset(Float.POSITIVE_INFINITY, 0f),
                            radius = 1400f,
                        ),
                    ) else Modifier),
            ) { content() }
        }
    }
}
