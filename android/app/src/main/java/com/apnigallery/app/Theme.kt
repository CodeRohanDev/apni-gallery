package com.apnigallery.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val Ink = Color(0xFF11153B)
val Cobalt = Color(0xFF2D46F5)
val Marigold = Color(0xFFFFB31F)
val Pink = Color(0xFFFFC2DA)
val Mint = Color(0xFFAEEBD2)

/** Marigold with the family (0), cobalt for this phone (1), mint for the tools (2). */
data class Accent(val fill: Color, val on: Color)
val LocalAccent = staticCompositionLocalOf { Accent(Cobalt, Color.White) }

private val light = lightColorScheme(
    primary = Cobalt, onPrimary = Color.White, primaryContainer = Color(0xFFDDE2FF), onPrimaryContainer = Ink,
    secondaryContainer = Color(0xFFDDE2FF), onSecondaryContainer = Ink,
    background = Color(0xFFF6F7FC), onBackground = Ink, surface = Color(0xFFF6F7FC), onSurface = Ink,
    surfaceVariant = Color(0xFFE6E9F6), onSurfaceVariant = Color(0xFF585D80), outline = Color(0xFF8388AA), outlineVariant = Color(0xFFDDE0F0),
    surfaceContainerLow = Color.White, surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFE6E9F6),
    inverseSurface = Ink, inverseOnSurface = Color.White, error = Color(0xFFC4213C), errorContainer = Color(0xFFFFDADF), onErrorContainer = Color(0xFF5C0015),
)
private val dark = darkColorScheme(
    primary = Color(0xFF93A2FF), onPrimary = Color(0xFF0A0F3D), primaryContainer = Color(0xFF2B3585), onPrimaryContainer = Color(0xFFE3E7FF),
    secondaryContainer = Color(0xFF2B3585), onSecondaryContainer = Color(0xFFE3E7FF),
    background = Color(0xFF0D1030), onBackground = Color(0xFFEEF0FF), surface = Color(0xFF0D1030), onSurface = Color(0xFFEEF0FF),
    surfaceVariant = Color(0xFF262B5C), onSurfaceVariant = Color(0xFFABB1DB), outline = Color(0xFF7A80AE), outlineVariant = Color(0xFF2D3266),
    surfaceContainerLow = Color(0xFF181C45), surfaceContainer = Color(0xFF181C45), surfaceContainerHigh = Color(0xFF1F2453), surfaceContainerHighest = Color(0xFF262B5C),
    inverseSurface = Color(0xFFEEF0FF), inverseOnSurface = Ink, error = Color(0xFFFF8C9C), errorContainer = Color(0xFF6B1226), onErrorContainer = Color(0xFFFFDADF),
)

@OptIn(ExperimentalTextApi::class)
private fun variable(id: Int) = FontFamily(listOf(400, 500, 600, 700).map {
    Font(id, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
})
private val Grotesk = variable(R.font.space_grotesk)
private val Anek = variable(R.font.anek_devanagari) // Space Grotesk has no Devanagari

private fun type(hindi: Boolean): Typography {
    val f = if (hindi) Anek else Grotesk
    // Devanagari needs room for its matras and must not be tightened
    fun s(size: Int, line: Int, w: Int, track: Double = 0.0) =
        TextStyle(fontFamily = f, fontWeight = FontWeight(w), fontSize = size.sp, lineHeight = (if (hindi) line + 4 else line).sp, letterSpacing = (if (hindi) 0.0 else track).sp)
    return Typography(
        displaySmall = s(42, 44, 700, -1.4), headlineLarge = s(34, 38, 700, -1.0), headlineMedium = s(28, 32, 700, -0.7), headlineSmall = s(24, 28, 700, -0.5),
        titleLarge = s(21, 26, 600, -0.3), titleMedium = s(17, 22, 600, -0.1), titleSmall = s(15, 20, 600),
        bodyLarge = s(16, 24, 400), bodyMedium = s(15, 21, 400), bodySmall = s(13, 18, 400),
        labelLarge = s(16, 20, 600), labelMedium = s(13, 16, 500), labelSmall = s(11, 14, 600),
    )
}
private val english = type(false)
private val hindi = type(true)
fun typeFor(hi: Boolean) = if (hi) hindi else english

@Composable
fun isDark() = when (Prefs.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }

@Composable
fun AppTheme(place: Int, content: @Composable () -> Unit) {
    val dark = isDark()
    val c = if (dark) com.apnigallery.app.dark else light
    @Composable fun fade(to: Color) = animateColorAsState(to, tween(380), label = "color").value
    val accent = Accent(fade(when (place) { 0 -> Marigold; 2 -> Mint; else -> if (dark) Color(0xFF4F67FF) else Cobalt }), fade(if (place == 1) Color.White else Ink))
    MaterialTheme(
        c.copy(
            background = fade(c.background), surface = fade(c.surface), onSurface = fade(c.onSurface), onBackground = fade(c.onBackground),
            surfaceContainer = fade(c.surfaceContainer), surfaceContainerLow = fade(c.surfaceContainerLow), surfaceVariant = fade(c.surfaceVariant),
        ),
        typography = typeFor(Prefs.hindi),
    ) { CompositionLocalProvider(LocalAccent provides accent, content = content) }
}
