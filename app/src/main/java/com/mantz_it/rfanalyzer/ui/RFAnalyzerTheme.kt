package com.mantz_it.rfanalyzer.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.mantz_it.rfanalyzer.R

/**
 * <h1>RF Analyzer - Theme</h1>
 *
 * Module:      RFAnalyzerTheme.kt
 * Description: The App Theme (RFAnalyzerTheme)
 *
 * @author Dennis Mantz
 * Copyright (C) 2025 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */


/**
 * "Il colore è il dato": black and greys everywhere, and the only colours are the ones of [strengthColor].
 * Text on a coloured surface is always [Night]: every colour of the scale is light enough for it.
 */
val Night = Color(0xFF0B0B0E)
val Card = Color(0xFF17171B)
val Raised = Color(0xFF24242A)
val Quiet = Color(0xFFB9B9C2)
val Good = Color(0xFF26DEB2)
val Warn = Color(0xFFFFC41C)
val Bad = Color(0xFFFF5A5F)

/** From the weakest to the strongest signal. */
val STRENGTH_COLORS = listOf(
    Color(0xFFBE9AFF), Color(0xFF54B2FF), Color(0xFF26DEB2), Color(0xFFA8E234), Color(0xFFFFC41C), Color(0xFFFF703A),
)

/** The colour at [x] from 0 (weak, violet) to 1 (strong, orange). */
fun strengthScale(x: Float): Color {
    val at = x.coerceIn(0f, 1f) * (STRENGTH_COLORS.size - 1)
    val i = at.toInt().coerceAtMost(STRENGTH_COLORS.size - 2)
    return lerp(STRENGTH_COLORS[i], STRENGTH_COLORS[i + 1], at - i)
}

/** The colour of a signal [snr] dB above the noise. */
fun strengthColor(snr: Float): Color = strengthScale((snr - WEAK_DB) / (STRONG_DB - WEAK_DB))

/** The ends of the scale, in dB above the noise. */
const val WEAK_DB = 8f
const val STRONG_DB = 28f

@OptIn(ExperimentalTextApi::class)
private fun flex(weight: Int, width: Float = 100f, optical: Float = 18f) = Font(
    R.font.google_sans_flex, FontWeight(weight),
    variationSettings = FontVariation.Settings(
        FontVariation.weight(weight), FontVariation.width(width), FontVariation.Setting("opsz", optical),
    ),
)

private val TextFont = FontFamily(flex(500), flex(600), flex(700), flex(800))
private val FigureFont = FontFamily(flex(800, 78f, 144f))
private const val TABULAR = "tnum"

/** The big, narrow figures of the frequency. */
val FigureStyle = TextStyle(
    fontFamily = FigureFont, fontWeight = FontWeight(800), fontSize = 100.sp,
    letterSpacing = (-0.033).em, lineHeight = 1.em, fontFeatureSettings = TABULAR,
)

private fun TextStyle.flex(weight: Int) =
    copy(fontFamily = TextFont, fontWeight = FontWeight(weight), letterSpacing = 0.sp, fontFeatureSettings = TABULAR)

private val AppTypography = Typography().run {
    copy(
        displayLarge = displayLarge.flex(800), displayMedium = displayMedium.flex(800), displaySmall = displaySmall.flex(800),
        headlineLarge = headlineLarge.flex(800), headlineMedium = headlineMedium.flex(800), headlineSmall = headlineSmall.flex(800),
        titleLarge = titleLarge.flex(800), titleMedium = titleMedium.flex(700), titleSmall = titleSmall.flex(700),
        bodyLarge = bodyLarge.flex(500), bodyMedium = bodyMedium.flex(500), bodySmall = bodySmall.flex(500),
        labelLarge = labelLarge.flex(700), labelMedium = labelMedium.flex(600), labelSmall = labelSmall.flex(600),
    )
}

/** Rounder than Material's: the cards of the forms, the buttons, the sheets. */
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp), small = RoundedCornerShape(20.dp), medium = RoundedCornerShape(24.dp),
    large = RoundedCornerShape(28.dp), extraLarge = RoundedCornerShape(36.dp),
)

enum class ColorTheme(val displayName: String) {
    RFANALYZER_DARK("Sintonia Theme (dark)"),
    RFANALYZER_LIGHT("Sintonia Theme (light)"),
    RFANALYZER_AUTO("Sintonia Theme (system setting)"),
    SYSTEM_DARK("System Theme (dark)"),
    SYSTEM_LIGHT("System Theme (light)"),
    SYSTEM_AUTO("System Theme (system setting)"),
}

private val DarkColorScheme = darkColorScheme(
    primary = Color.White, onPrimary = Night,
    primaryContainer = Raised, onPrimaryContainer = Color.White,
    secondary = Quiet, onSecondary = Night,
    secondaryContainer = Raised, onSecondaryContainer = Color.White,
    tertiary = Color.White, onTertiary = Night,
    tertiaryContainer = Raised, onTertiaryContainer = Color.White,
    error = Bad, onError = Night,
    errorContainer = Color(0xFF4A1A1D), onErrorContainer = Color(0xFFFFDAD9),
    background = Color.Black, onBackground = Color.White,
    surface = Color.Black, onSurface = Color.White,
    surfaceVariant = Raised, onSurfaceVariant = Quiet,
    surfaceDim = Color.Black, surfaceBright = Raised,
    surfaceContainerLowest = Color.Black, surfaceContainerLow = Card, surfaceContainer = Card,
    surfaceContainerHigh = Raised, surfaceContainerHighest = Raised,
    outline = Color(0xFF85858F), outlineVariant = Color(0xFF3A3A42),
    inverseSurface = Color.White, inverseOnSurface = Night, inversePrimary = Night,
    surfaceTint = Color.Transparent,
)

private val LightColorScheme = lightColorScheme(
    primary = Night, onPrimary = Color.White,
    primaryContainer = Color(0xFFE1E1E8), onPrimaryContainer = Night,
    secondary = Color(0xFF55555F), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE1E1E8), onSecondaryContainer = Night,
    tertiary = Night, onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE1E1E8), onTertiaryContainer = Night,
    error = Color(0xFFB3261E), onError = Color.White,
    background = Color(0xFFF7F7FA), onBackground = Night,
    surface = Color(0xFFF7F7FA), onSurface = Night,
    surfaceVariant = Color(0xFFE1E1E8), onSurfaceVariant = Color(0xFF55555F),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFECECF1), surfaceContainer = Color(0xFFECECF1),
    surfaceContainerHigh = Color(0xFFE1E1E8), surfaceContainerHighest = Color(0xFFE1E1E8),
    outline = Color(0xFF75757F), outlineVariant = Color(0xFFC9C9D1),
    inverseSurface = Night, inverseOnSurface = Color.White, inversePrimary = Color.White,
    surfaceTint = Color.Transparent,
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RFAnalyzerTheme(
    colorTheme: ColorTheme = ColorTheme.RFANALYZER_DARK,
    content: @Composable () -> Unit
) {
    // Dynamic color is available on Android 12+
    val dynamicColorSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val context = LocalContext.current

    val colorScheme = when (colorTheme) {
        ColorTheme.RFANALYZER_AUTO -> if (isSystemInDarkTheme()) DarkColorScheme else LightColorScheme
        ColorTheme.RFANALYZER_DARK -> DarkColorScheme
        ColorTheme.RFANALYZER_LIGHT -> LightColorScheme
        ColorTheme.SYSTEM_AUTO -> if (dynamicColorSupported) {
            if (isSystemInDarkTheme()) dynamicDarkColorScheme(context)
            else dynamicLightColorScheme(context)
        } else {
            if (isSystemInDarkTheme()) DarkColorScheme else LightColorScheme
        }
        ColorTheme.SYSTEM_DARK -> if (dynamicColorSupported) dynamicDarkColorScheme(context) else DarkColorScheme
        ColorTheme.SYSTEM_LIGHT -> if (dynamicColorSupported) dynamicLightColorScheme(context) else LightColorScheme
    }

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        shapes = AppShapes,
        typography = AppTypography,
        content = content
    )
}
