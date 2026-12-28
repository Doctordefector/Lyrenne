package com.lyrenne.android.ui.components

import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.ui.theme.ArtHues
import com.lyrenne.android.ui.theme.TintSurface
import com.lyrenne.android.ui.theme.animatedTint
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
 * Playback position that glides. The player reports five times a second; between reports this runs
 * on from the last one (capped a second ahead), so karaoke fill and progress do not step. Moves
 * every [frameMs], not every screen refresh: at 120 Hz that kept the whole phone drawing for a bar
 * that moves a pixel or two a second. Frozen while paused.
 */
@Composable
fun rememberSmoothPosition(now: NowPlaying, frameMs: Long = PLAYER_FRAME_MS): () -> Long {
    var base by remember { mutableLongStateOf(now.positionMs) }
    var at by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(now.positionMs, now.track?.id) {
        base = now.positionMs
        at = System.currentTimeMillis()
    }
    LaunchedEffect(now.isPlaying) {
        while (now.isPlaying) pacedFrame(frameMs) { frame = it }
    }
    return {
        @Suppress("UNUSED_EXPRESSION") frame
        if (now.isPlaying) base + (System.currentTimeMillis() - at).coerceIn(0, 1000) else base
    }
}

/**
 * The room colour behind the full player: three soft blobs in the cover's hues drifting over the
 * page and swelling with the music, at most 30 times a second and only while it plays. When things
 * should hold still ([holdStill]) it is a two-stop gradient. The draw reads the clock inside the
 * Canvas lambda, so a frame redraws without recomposing anything.
 */
@Composable
fun ArtBackdrop(hues: ArtHues, playing: Boolean, modifier: Modifier = Modifier, base: Color = Color(0xFF121110)) {
    val a = animatedTint(hues, TintSurface.BlobA, 0)
    val b = animatedTint(hues, TintSurface.BlobB, 1)
    val c = animatedTint(hues, TintSurface.BlobC, 2)
    val still = holdStill()
    val clock = LocalGlow.current?.clock ?: rememberGlowClock(playing && !still, PLAYER_FRAME_MS)
    Canvas(modifier.graphicsLayer()) {
        drawRect(base)
        if (still) {
            drawRect(Brush.verticalGradient(listOf(a, base)))
            return@Canvas
        }
        val t = clock.time.floatValue
        val energy = clock.energy.floatValue
        val w = size.width
        val h = size.height
        val r = max(w, h) * (0.68f + 0.12f * energy)
        val glow = 0.78f + 0.22f * energy
        val k = 2f * Math.PI.toFloat() / 40f
        fun blob(color: Color, cx: Float, cy: Float) =
            drawCircle(Brush.radialGradient(listOf(color.copy(alpha = glow), color.copy(alpha = 0f)), Offset(cx, cy), r), r, Offset(cx, cy))
        blob(a, w * (0.3f + 0.2f * sin(t * k)), h * (0.18f + 0.1f * cos(t * k * 0.8f)))
        blob(b, w * (0.8f + 0.15f * cos(t * k * 1.3f)), h * (0.45f + 0.15f * sin(t * k * 0.6f)))
        blob(c, w * (0.25f + 0.2f * cos(t * k * 0.7f)), h * (0.85f + 0.1f * sin(t * k * 1.1f)))
        // Keep the bottom calm under the controls and cards
        drawRect(Brush.verticalGradient(0.55f to Color.Transparent, 1f to base.copy(alpha = 0.65f)))
    }
}
