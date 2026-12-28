package com.lyrenne.desktop.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import coil3.compose.AsyncImage
import com.lyrenne.desktop.ui.theme.GlowClock
import com.lyrenne.desktop.ui.theme.LocalReduceMotion
import kotlin.math.sin

/**
 * The clock the page glow runs on, for anything else that moves with the music. Sharing it means
 * the app has one animation loop, so a second moving thing adds no frames. Null outside the app
 * window.
 */
val LocalGlowClock = staticCompositionLocalOf<GlowClock?> { null }

/**
 * A cover that fades into the next one instead of blinking. The old cover stays until the new one
 * has loaded, so a slow connection never shows a hole.
 */
@Composable
fun FadingCover(url: String?, contentDescription: String?, modifier: Modifier = Modifier) {
    val still = LocalReduceMotion.current
    var settled by remember { mutableStateOf(url) }
    val covers = if (settled == url) listOf(url) else listOf(settled, url)
    Box(modifier) {
        covers.forEach { cover ->
            key(cover) {
                val alpha = remember { Animatable(if (cover == settled) 1f else 0f) }
                var loaded by remember { mutableStateOf(false) }
                if (cover != settled && loaded) LaunchedEffect(Unit) {
                    if (still) alpha.snapTo(1f) else alpha.animateTo(1f, tween(350))
                    settled = cover
                }
                AsyncImage(
                    model = cover,
                    contentDescription = contentDescription.takeIf { cover == url },
                    contentScale = ContentScale.Crop,
                    onSuccess = { loaded = true },
                    onError = { loaded = true },
                    modifier = Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.value },
                )
            }
        }
    }
}

/** The bars on the row that is playing. They move with the music, and rest while it is paused. */
@Composable
fun PlayingBars(color: Color, modifier: Modifier = Modifier) {
    val clock = LocalGlowClock.current
    Canvas(modifier.semantics { contentDescription = "Playing" }) {
        val t = clock?.time?.floatValue ?: 0f
        val energy = clock?.energy?.floatValue ?: GlowClock.RESTING
        val bar = size.width / 6.2f
        val gap = bar * 0.73f
        val left = (size.width - 4 * bar - 3 * gap) / 2
        for (i in 0 until 4) {
            val wave = 0.5f + 0.5f * sin(t * (5.1f + 1.3f * i) + i * 1.9f)
            val h = size.height * (0.20f + (0.25f + 0.50f * energy) * wave).coerceIn(0.16f, 0.92f)
            drawRoundRect(color, Offset(left + i * (bar + gap), size.height * 0.94f - h), Size(bar, h), CornerRadius(bar / 2))
        }
    }
}

/** Fades a page in when [page] changes. Only in: the old page is gone at once, so nothing is drawn twice. */
@Composable
fun Modifier.fadeInOn(page: Any): Modifier {
    val still = LocalReduceMotion.current
    val alpha = remember(page) { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(page) { alpha.animateTo(1f, tween(180)) }
    return graphicsLayer { this.alpha = alpha.value }
}
