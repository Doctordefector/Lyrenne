package com.lyrenne.desktop.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import com.lyrenne.desktop.playback.MusicLevel
import com.lyrenne.desktop.ui.stage.StageColors
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * True when Lyrenne should hold still: Settings > Appearance > Reduce motion. Provided by
 * [LyrenneTheme], so every window has it.
 */
val LocalReduceMotion = staticCompositionLocalOf { false }

/**
 * What the glow moves by. Read in draw only, so a frame redraws and recomposes nothing. Both stand
 * still while the loop in [rememberGlowClock] is not running.
 */
@Stable
class GlowClock {
    /** Seconds of drift. Runs faster through loud passages. */
    val time = mutableFloatStateOf(0f)
    /** How strongly the music is playing, 0 to 1. */
    val energy = mutableFloatStateOf(RESTING)

    internal fun step(seconds: Float, level: Float?) {
        // No meter (Linux, macOS): one slow breath every eight seconds
        val target = level ?: (0.5f + 0.3f * sin(time.floatValue * 0.8f))
        energy.floatValue += (target - energy.floatValue) * (seconds * 9f).coerceAtMost(1f)
        time.floatValue += seconds * (0.7f + 0.9f * energy.floatValue)
    }

    companion object {
        const val RESTING = 0.35f
    }
}

/**
 * Waits for the next step of [periodMs] on a grid every caller shares, so the glow and the word
 * highlight move on the same frames instead of each asking the window for its own.
 */
internal suspend fun framePause(periodMs: Long) = delay(periodMs - (System.nanoTime() / 1_000_000L) % periodMs)

/** Time between frames of the glow behind the pages. Slower than Stage's: nobody is watching it. */
const val PAGE_GLOW_FRAME_MS = 66L

/**
 * [running] is whether there is anything to move for (playing, not minimised, not Reduce motion).
 * With [focused] false, a player left open beside other work, it runs at half the rate; under a
 * game or anything else in full screen it stops.
 */
@Composable
fun rememberGlowClock(running: Boolean, focused: Boolean = true): GlowClock {
    val clock = remember { GlowClock() }
    LaunchedEffect(running, focused) {
        if (!running) return@LaunchedEffect
        var last = -1L
        while (true) {
            if (!focused && FullScreenApp.covers()) { last = -1L; delay(2_000); continue }
            withFrameNanos { now ->
                if (last > 0) clock.step(((now - last) / 1e9f).coerceIn(0f, 0.2f), MusicLevel.now())
                last = now
            }
            framePause(if (focused) PAGE_GLOW_FRAME_MS else PAGE_GLOW_FRAME_MS * 2)
        }
    }
    return clock
}

/** Whether some other app has the screen to itself (a game, a film, a presentation). Asked at most every two seconds. */
private object FullScreenApp {
    private var askedAt = 0L
    private var answer = false

    fun covers(): Boolean {
        if (!com.lyrenne.desktop.Platform.isWindows) return false
        val now = System.nanoTime()
        if (now - askedAt > 2_000_000_000L) {
            askedAt = now
            answer = try {
                val state = com.sun.jna.ptr.IntByReference()
                val hr = com.sun.jna.Function.getFunction("shell32", "SHQueryUserNotificationState").invokeInt(arrayOf(state))
                hr == 0 && state.value in 2..4 // QUNS_BUSY, QUNS_RUNNING_D3D_FULL_SCREEN, QUNS_PRESENTATION_MODE
            } catch (_: Throwable) { false }
        }
        return answer
    }
}

/**
 * How much of the cover's colour reaches the page, at the loudest moment. A tint in the room, not a light
 * show: 0.74 and 0.17, the most 4.5:1 text allows (`GlowContrastTest`), were tried and were too much.
 */
internal const val PAGE_GLOW_DARK = 0.40f
internal const val PAGE_GLOW_LIGHT = 0.10f

/**
 * The cover's colours glowing behind the whole app: the one background every page, the rail, the
 * side panel and the player dock share. Those are tinted glass ([glass]) over it, and since the
 * glow is already soft they look frosted without blurring anything.
 */
@Composable
fun PageGlow(clock: GlowClock, colors: State<StageColors>, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val c = colors.value
        drawGlow(c.blobs, clock, if (c.dark) PAGE_GLOW_DARK else PAGE_GLOW_LIGHT)
    }
}

/** Slow overlapping lights on Lissajous paths. Radial gradients only: no blur, no bitmap, a few fills a frame. */
@Suppress("DEPRECATION", "DEPRECATION_ERROR") // asFrameworkPaint: Compose 1.13 names a replacement it does not ship
internal fun DrawScope.drawGlow(blobs: List<Color>, clock: GlowClock, strength: Float) {
    val t = clock.time.floatValue
    val energy = clock.energy.floatValue
    val alpha = strength * (0.80f + 0.20f * energy)
    val reach = max(size.width, size.height)
    LIGHTS.forEachIndexed { i, l ->
        val center = Offset(size.width * (l.x + l.dx * sin(t * l.sx + l.phase)), size.height * (l.y + l.dy * cos(t * l.sy + l.phase)))
        val radius = reach * l.r * (0.97f + 0.05f * energy)
        val color = blobs[i % blobs.size]
        val paint = Paint()
        Brush.radialGradient(
            0f to color.copy(alpha = alpha), 0.5f to color.copy(alpha = alpha * 0.45f), 1f to color.copy(alpha = 0f),
            center = center, radius = radius,
        ).applyTo(size, paint, 1f)
        // A light this wide and this dim has fewer steps than pixels: undithered it shows as rings
        paint.asFrameworkPaint().isDither = true
        drawIntoCanvas { it.drawCircle(center, radius, paint) }
    }
}

private class Light(val x: Float, val y: Float, val dx: Float, val dy: Float, val sx: Float, val sy: Float, val phase: Float, val r: Float)

private val LIGHTS = listOf(
    Light(0.22f, 0.06f, 0.16f, 0.12f, 0.062f, 0.051f, 0.0f, 0.50f),
    Light(0.86f, 0.36f, 0.12f, 0.22f, 0.047f, 0.068f, 2.1f, 0.54f),
    Light(0.42f, 0.98f, 0.26f, 0.10f, 0.055f, 0.041f, 4.0f, 0.44f),
)

/** [color] as tinted glass over the glow. Dark glass is the clearer: light text has contrast to spare. */
fun glassTint(color: Color) = color.copy(alpha = color.alpha * if (color.luminance() < 0.5f) 0.45f else 0.58f)

/** A floating pane of glass: [tint] over the glow, a sheen from above and a hairline rim lit at the top. */
fun Modifier.glass(shape: Shape, tint: Color, rim: Color): Modifier = clip(shape).drawWithContent {
    drawRect(tint)
    drawRect(Brush.verticalGradient(0f to rim.copy(alpha = 0.025f), 0.6f to Color.Transparent))
    drawContent()
    val outline = shape.createOutline(size, layoutDirection, this)
    drawOutlineRim(outline, rim)
}

private fun DrawScope.drawOutlineRim(outline: androidx.compose.ui.graphics.Outline, rim: Color) {
    val stroke = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()) // half of it is clipped away
    val brush = Brush.verticalGradient(0f to rim.copy(alpha = 0.12f), 1f to rim.copy(alpha = 0.05f))
    when (outline) {
        is androidx.compose.ui.graphics.Outline.Rounded -> drawRoundRect(brush, cornerRadius = outline.roundRect.topLeftCornerRadius, style = stroke)
        else -> drawRect(brush, style = stroke)
    }
}
