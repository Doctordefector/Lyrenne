package com.lyrenne.android.ui.components

import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.withFrameMillis
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.ui.theme.ArtHues
import com.lyrenne.android.ui.theme.TintSurface
import com.lyrenne.android.ui.theme.animatedTint
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** True when the user turned animations off in system settings. */
@Composable
fun reducedMotion(): Boolean {
    val context = LocalContext.current
    return remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}

/**
 * Playback position that moves every frame. The player reports five times a second; between
 * reports this runs on from the last one (capped a second ahead), so karaoke fill and progress
 * glide instead of stepping. Frozen while paused.
 */
@Composable
fun rememberSmoothPosition(now: NowPlaying): () -> Long {
    var base by remember { mutableLongStateOf(now.positionMs) }
    var at by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(now.positionMs, now.track?.id) {
        base = now.positionMs
        at = System.currentTimeMillis()
    }
    LaunchedEffect(now.isPlaying) {
        while (now.isPlaying) withFrameMillis { frame = it }
    }
    return {
        @Suppress("UNUSED_EXPRESSION") frame
        if (now.isPlaying) base + (System.currentTimeMillis() - at).coerceIn(0, 1000) else base
    }
}

/**
 * The room colour: three soft blobs in the cover's hues drifting over the page, ~40 s per loop,
 * drawn at most 30 times a second and only while music plays. With reduced motion it is a still
 * two-stop gradient. The draw reads the clock inside the Canvas lambda, so a frame redraws
 * without recomposing anything.
 */
@Composable
fun ArtBackdrop(hues: ArtHues, playing: Boolean, modifier: Modifier = Modifier, base: Color = Color(0xFF121110)) {
    val a = animatedTint(hues, TintSurface.BlobA, 0)
    val b = animatedTint(hues, TintSurface.BlobB, 1)
    val c = animatedTint(hues, TintSurface.BlobC, 2)
    val still = reducedMotion()
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing, still) {
        if (still) return@LaunchedEffect
        var last = System.nanoTime()
        while (playing) {
            val now = System.nanoTime()
            t += (now - last) / 1e9f
            last = now
            delay(33)
        }
    }
    Canvas(modifier) {
        drawRect(base)
        if (still) {
            drawRect(Brush.verticalGradient(listOf(a, base)))
            return@Canvas
        }
        val w = size.width
        val h = size.height
        val r = max(w, h) * 0.75f
        val k = 2f * Math.PI.toFloat() / 40f
        fun blob(color: Color, cx: Float, cy: Float) =
            drawCircle(Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), Offset(cx, cy), r), r, Offset(cx, cy))
        blob(a, w * (0.3f + 0.2f * sin(t * k)), h * (0.18f + 0.1f * cos(t * k * 0.8f)))
        blob(b, w * (0.8f + 0.15f * cos(t * k * 1.3f)), h * (0.45f + 0.15f * sin(t * k * 0.6f)))
        blob(c, w * (0.25f + 0.2f * cos(t * k * 0.7f)), h * (0.85f + 0.1f * sin(t * k * 1.1f)))
        // Keep the bottom calm under the controls and cards
        drawRect(Brush.verticalGradient(0.55f to Color.Transparent, 1f to base.copy(alpha = 0.65f)))
    }
}
