package com.lyrenne.android.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Lyrenne's own palette, the same tokens as the desktop app, the site and the app mark: bronze on
 * warm near-black. The accent #A37C43 is a fill only; text that has to read as the accent uses the
 * lighter gold. Every role is set, so nothing falls back to Material's purple baseline.
 */
val LyrenneBronze = Color(0xFFA37C43)
val LyrenneGold = Color(0xFFE3C089)

internal val LyrenneDark = darkColorScheme(
    primary = LyrenneGold,
    onPrimary = Color(0xFF2A1B06),
    primaryContainer = Color(0xFF4A3819),
    onPrimaryContainer = Color(0xFFF7E2BC),
    secondary = Color(0xFFD3C3AA),
    onSecondary = Color(0xFF2A2015),
    secondaryContainer = Color(0xFF5A4A33),
    onSecondaryContainer = Color(0xFFF1E4CE),
    tertiary = Color(0xFFC4B197),
    onTertiary = Color(0xFF241B0E),
    tertiaryContainer = Color(0xFF443725),
    onTertiaryContainer = Color(0xFFEDE0CB),
    background = Color(0xFF121110),
    onBackground = Color(0xFFECE8E2),
    surface = Color(0xFF181715),
    onSurface = Color(0xFFECE8E2),
    surfaceVariant = Color(0xFF27241F),
    onSurfaceVariant = Color(0xFFC7C0B6),
    outline = Color(0xFF958E84),
    outlineVariant = Color(0xFF3A3530),
    surfaceTint = LyrenneGold,
    surfaceBright = Color(0xFF3A3530),
    surfaceDim = Color(0xFF121110),
    surfaceContainerLowest = Color(0xFF0D0C0B),
    surfaceContainerLow = Color(0xFF161513),
    surfaceContainer = Color(0xFF1D1B19),
    surfaceContainerHigh = Color(0xFF2A2622),
    surfaceContainerHighest = Color(0xFF332E29),
    inverseSurface = Color(0xFFE8E6E2),
    inverseOnSurface = Color(0xFF1F1B16),
    inversePrimary = Color(0xFF6B4E1F),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF3D0907),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
    scrim = Color(0xFF000000),
)

private val LyrenneShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(12.dp),
    extraLarge = RoundedCornerShape(20.dp),
)

@Composable
fun LyrenneTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = LyrenneDark, shapes = LyrenneShapes, typography = LyrenneTypography) {
        // Text outside a Surface would otherwise default to black, which on this page is invisible
        CompositionLocalProvider(LocalContentColor provides LyrenneDark.onSurface, content = content)
    }
}
