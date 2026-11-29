package com.lyrenne.android.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.lyrenne.android.R

/**
 * Plus Jakarta Sans, bundled (SIL OFL, licence in assets/licenses). One variable file per style;
 * each weight is an instance of the weight axis. Sizes follow design/LYRENNE_LOOK.md "Type".
 */
@OptIn(ExperimentalTextApi::class)
private fun jakarta(weight: Int, italic: Boolean = false) = Font(
    resId = if (italic) R.font.plus_jakarta_sans_italic else R.font.plus_jakarta_sans,
    weight = FontWeight(weight),
    style = if (italic) FontStyle.Italic else FontStyle.Normal,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

val Jakarta = FontFamily(
    listOf(400, 500, 600, 700, 800).flatMap { listOf(jakarta(it), jakarta(it, italic = true)) }
)

private fun style(size: Int, line: Int, weight: Int, tracking: Double = 0.0) = TextStyle(
    fontFamily = Jakarta,
    fontWeight = FontWeight(weight),
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = (tracking / size).em,
)

val LyrenneTypography = Typography(
    displayLarge = style(34, 40, 800, -0.5),
    displayMedium = style(34, 40, 800, -0.5),
    displaySmall = style(30, 36, 800, -0.4),
    headlineLarge = style(28, 34, 800, -0.4),
    headlineMedium = style(24, 30, 700, -0.3),
    headlineSmall = style(22, 28, 700, -0.2),
    titleLarge = style(20, 26, 700, -0.2),
    titleMedium = style(16, 22, 600),
    titleSmall = style(14, 20, 600),
    bodyLarge = style(15, 22, 400),
    bodyMedium = style(14, 20, 500),
    bodySmall = style(12, 16, 500),
    labelLarge = style(14, 20, 600, 0.1),
    labelMedium = style(12, 16, 600, 0.2),
    labelSmall = style(11, 14, 600, 0.2),
)

/** Styles Material has no slot for. */
object LyrenneText {
    val lyricsPhone = style(28, 35, 800, -0.3)
    val lyricsWide = style(36, 45, 800, -0.4)
    val lyricsCard = style(20, 26, 800, -0.2)
    val playerTitle = style(24, 30, 700, -0.3)
    val romanization = TextStyle(fontFamily = Jakarta, fontWeight = FontWeight(500), fontStyle = FontStyle.Italic)
}

/** Shape, spacing and size tokens. */
object LyrenneTokens {
    val gutter = 20.dp
    val shelfGap = 14.dp
    val sectionGap = 28.dp
    val rowHeight = 60.dp
    val tileWidth = 156.dp
    val radiusSmall = 6.dp
    val radiusCard = 12.dp
    val radiusDock = 20.dp
    val radiusField = 28.dp
    val dockHeight = 64.dp
    val barHeight = 64.dp
    val wideBreakpoint = 840.dp
    val queueBreakpoint = 1200.dp
}
