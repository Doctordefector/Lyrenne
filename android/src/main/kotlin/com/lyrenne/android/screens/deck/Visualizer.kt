package com.lyrenne.android.screens.deck

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.lerp
import com.lyrenne.android.audio.AudioTap
import com.lyrenne.android.audio.Levels
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

/** The visualizer's numbers, kept apart from drawing so they are unit tested. */
internal object VisualizerMath {
    /**
     * [count] bar heights, each 0..1, mirrored around the middle: bass in the centre, mids halfway
     * out, treble at the edges, and the beat lifting the centre. AudioTap gives three bands, not a
     * spectrum, so the bars between them are blends; a slow sway from [t] (seconds) keeps a held
     * chord from freezing into a flat shape.
     */
    fun bars(count: Int, levels: Levels, t: Float): FloatArray {
        val half = (count - 1) / 2f
        return FloatArray(count) { i ->
            val f = if (half > 0f) abs(i - half) / half else 0f
            val band = if (f < 0.5f) mix(levels.bass, levels.mid, f / 0.5f) else mix(levels.mid, levels.treble, (f - 0.5f) / 0.5f)
            val sway = 0.85f + 0.15f * sin(t * 3.1f + i * 0.9f)
            (band * sway + levels.beat * 0.25f * (1f - f)).coerceIn(0f, 1f)
        }
    }

    /** Moves [current] toward [target] in place: up fast so hits land, down slowly so bars fall rather than blink. */
    fun smooth(current: FloatArray, target: FloatArray) {
        for (i in current.indices) {
            val goal = target.getOrElse(i) { 0f }
            current[i] += (goal - current[i]) * if (goal > current[i]) ATTACK else RELEASE
        }
    }

    private fun mix(a: Float, b: Float, f: Float) = a + (b - a) * f
    private const val ATTACK = 0.6f
    private const val RELEASE = 0.18f
}

private const val FRAME_MS = 33L

/**
 * Bars that move with Lyrenne's own audio (AudioTap, so only what Lyrenne plays, and no microphone
 * permission), at about 30 fps, in the theme's primary colour. Updates only redraw the canvas;
 * nothing recomposes. Stops ticking once paused and settled, so a paused deck costs nothing.
 */
@Composable
internal fun Visualizer(playing: Boolean, modifier: Modifier = Modifier, bars: Int = 31) {
    val heights = remember(bars) { FloatArray(bars) }
    var frame by remember { mutableIntStateOf(0) }
    var beat by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing, bars) {
        val start = System.nanoTime()
        while (true) {
            val levels = if (playing) AudioTap.audible() else Levels()
            VisualizerMath.smooth(heights, VisualizerMath.bars(bars, levels, (System.nanoTime() - start) / 1e9f))
            beat += (levels.beat - beat) * 0.5f
            frame++
            if (!playing && heights.all { it < 0.005f }) break
            delay(FRAME_MS)
        }
    }
    val bright = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.primaryContainer
    Canvas(modifier) {
        // Reading the tick here, in draw, is what redraws each frame without recomposing
        if (frame < 0) return@Canvas
        val w = size.width
        val h = size.height
        // A soft wash behind the bars on the beat
        drawCircle(bright.copy(alpha = 0.10f * beat), radius = min(w, h) * 0.55f, center = Offset(w / 2, h / 2))
        val slot = w / bars
        val barWidth = slot * 0.62f
        val minHeight = barWidth
        for (i in 0 until bars) {
            val v = heights[i]
            val barHeight = (minHeight + (h * 0.9f - minHeight) * v)
            drawRoundRect(
                color = lerp(dim, bright, (0.35f + v).coerceAtMost(1f)),
                topLeft = Offset(i * slot + (slot - barWidth) / 2, (h - barHeight) / 2),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2),
            )
        }
    }
}
