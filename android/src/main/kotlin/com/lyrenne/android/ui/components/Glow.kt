package com.lyrenne.android.ui.components

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import coil3.compose.AsyncImage
import com.lyrenne.android.audio.AudioTap
import com.lyrenne.android.ui.theme.ArtHues
import com.lyrenne.android.ui.theme.LyrenneTokens
import com.lyrenne.android.ui.theme.TintSurface
import com.lyrenne.android.ui.theme.tint
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * What everything that moves with the music moves by. Read in draw only, so a frame redraws and
 * recomposes nothing. Twin of the desktop's `ui/theme/Glow.kt`.
 */
@Stable
class GlowClock {
    /** Seconds of drift. Runs faster through loud passages. */
    val time = mutableFloatStateOf(0f)
    /** How strongly the music is playing, 0 to 1. */
    val energy = mutableFloatStateOf(RESTING)

    internal fun step(seconds: Float, level: Float?) {
        // Loudness unknown (just after a seek): one slow breath every eight seconds
        val target = level ?: (0.5f + 0.3f * sin(time.floatValue * 0.8f))
        energy.floatValue += (target - energy.floatValue) * (seconds * 9f).coerceAtMost(1f)
        time.floatValue += seconds * (0.7f + 0.9f * energy.floatValue)
    }

    companion object {
        const val RESTING = 0.35f
    }
}

/** Time between frames of the glow behind the pages, and of the full player's. */
const val PAGE_FRAME_MS = 66L
const val PLAYER_FRAME_MS = 33L

/**
 * One frame every [periodMs], on a grid shared by every caller: the glow, the seek bar and the
 * lyrics then land on the same screen refresh, instead of each waking the phone for its own.
 * Waits for as long as the app is not on screen.
 */
suspend fun pacedFrame(periodMs: Long, onFrame: (Long) -> Unit) {
    delay(periodMs - (System.nanoTime() / 1_000_000L) % periodMs)
    withFrameNanos(onFrame)
}

@Composable
fun rememberGlowClock(running: Boolean, frameMs: Long): GlowClock {
    val clock = remember { GlowClock() }
    LaunchedEffect(running, frameMs) {
        if (!running) return@LaunchedEffect
        var last = -1L
        while (true) pacedFrame(frameMs) { now ->
            if (last > 0) clock.step(((now - last) / 1e9f).coerceIn(0f, 0.2f), AudioTap.loudness())
            last = now
        }
    }
    return clock
}

/** The app's glow: its clock, the cover's lights, and the size of the page they shine on. */
@Stable
class Glow(val clock: GlowClock, private val a: State<Color>, private val b: State<Color>, private val c: State<Color>) {
    var page by mutableStateOf(Size.Zero)
    val lights get() = listOf(a.value, b.value, c.value)
}

/** Null outside the app's own window (the deck, the Glyph tools). */
val LocalGlow = staticCompositionLocalOf<Glow?> { null }

@Composable
fun rememberGlow(hues: ArtHues, clock: GlowClock): Glow {
    val a = animateColorAsState(tint(hues.at(0), TintSurface.BlobA), tween(600), label = "glow")
    val b = animateColorAsState(tint(hues.at(1), TintSurface.BlobB), tween(600), label = "glow")
    val c = animateColorAsState(tint(hues.at(2), TintSurface.BlobC), tween(600), label = "glow")
    return remember(clock) { Glow(clock, a, b, c) }
}

/**
 * True when the glow should hold still: animations off in system settings, the battery saver on, or
 * a phone Android itself calls low on memory.
 */
@Composable
fun holdStill(): Boolean {
    val context = LocalContext.current
    val power = remember { context.getSystemService(Context.POWER_SERVICE) as PowerManager }
    val lowRam = remember { (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).isLowRamDevice }
    var saving by remember { mutableStateOf(power.isPowerSaveMode) }
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { saving = power.isPowerSaveMode }
        }
        context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        onDispose { context.unregisterReceiver(receiver) }
    }
    return reducedMotion() || lowRam || saving
}

/**
 * How much of the cover's colour reaches the page, at the loudest moment. A tint in the room, not a
 * light show: 0.74, the most 4.5:1 text allows (`GlowContrastTest`), was tried and was too much.
 */
internal const val PAGE_GLOW = 0.40f

/** How much of its own colour glass keeps. */
internal const val GLASS = 0.45f

/** The cover's colours glowing behind the whole app. A layer of its own, so a frame redraws no page. */
@Composable
fun PageGlow(glow: Glow, base: Color, visible: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier.graphicsLayer()) {
        if (glow.page != size) glow.page = size
        drawRect(base)
        if (visible) drawLights(glow, size)
    }
}

/** Slow overlapping lights. Radial gradients only: no blur, no bitmap, three fills a frame. */
private fun DrawScope.drawLights(glow: Glow, page: Size) {
    val t = glow.clock.time.floatValue
    val energy = glow.clock.energy.floatValue
    val alpha = PAGE_GLOW * (0.80f + 0.20f * energy)
    val reach = max(page.width, page.height)
    val colors = glow.lights
    LIGHTS.forEachIndexed { i, l ->
        val center = Offset(page.width * (l.x + l.dx * sin(t * l.sx + l.phase)), page.height * (l.y + l.dy * cos(t * l.sy + l.phase)))
        val radius = reach * l.r * (0.97f + 0.05f * energy)
        val color = colors[i]
        drawCircle(
            Brush.radialGradient(
                0f to color.copy(alpha = alpha), 0.5f to color.copy(alpha = alpha * 0.45f), 1f to color.copy(alpha = 0f),
                center = center, radius = radius,
            ),
            radius, center,
        )
    }
}

private class Light(val x: Float, val y: Float, val dx: Float, val dy: Float, val sx: Float, val sy: Float, val phase: Float, val r: Float)

private val LIGHTS = listOf(
    Light(0.22f, 0.06f, 0.16f, 0.12f, 0.062f, 0.051f, 0.0f, 0.50f),
    Light(0.86f, 0.36f, 0.12f, 0.22f, 0.047f, 0.068f, 2.1f, 0.54f),
    Light(0.42f, 0.98f, 0.26f, 0.10f, 0.055f, 0.041f, 4.0f, 0.44f),
)

/** This colour as glass over the glow, for cards and pills that sit still on the page. */
fun Color.glass() = copy(alpha = alpha * GLASS)

/**
 * Glass for what floats over scrolling lists, the player card and the tab bar. Only the light gets
 * through: the glow is drawn again inside it, over the page colour, so a list passing underneath
 * never shows. That is what frosted glass looks like, for the price of a few small fills.
 */
fun Modifier.floatingGlass(shape: Shape, base: Color, tint: Color): Modifier = composed {
    val glow = LocalGlow.current
    var at by remember { mutableStateOf(Offset.Zero) }
    onGloballyPositioned { at = it.positionInRoot() }.clip(shape).drawWithContent {
        drawRect(base)
        if (glow != null && glow.page != Size.Zero) clipRect { translate(-at.x, -at.y) { drawLights(glow, glow.page) } }
        drawRect(tint)
        drawRect(Brush.verticalGradient(0f to Color.White.copy(alpha = SHEEN), 0.6f to Color.Transparent))
        drawContent()
    }
}

internal const val SHEEN = 0.025f

/** The player card's cover: fades into the next one instead of blinking, and settles back while paused. */
@Composable
fun FadingArt(url: String?, modifier: Modifier = Modifier, resting: Boolean) {
    val scale by animateFloatAsState(if (resting) 0.92f else 1f, tween(320), label = "rest")
    var settled by remember { mutableStateOf(url) }
    Box(modifier.graphicsLayer { scaleX = scale; scaleY = scale }.clip(RoundedCornerShape(LyrenneTokens.radiusSmall))) {
        // The old cover stays underneath until the new one has loaded, so a slow connection shows no hole
        (if (settled == url) listOf(url) else listOf(settled, url)).forEach { cover ->
            key(cover) {
                val alpha = remember { Animatable(if (cover == settled) 1f else 0f) }
                var loaded by remember { mutableStateOf(false) }
                if (cover != settled && loaded) LaunchedEffect(Unit) { alpha.animateTo(1f, tween(350)); settled = cover }
                AsyncImage(
                    model = cover, contentDescription = null, contentScale = ContentScale.Crop,
                    onSuccess = { loaded = true }, onError = { loaded = true },
                    modifier = Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.value },
                )
            }
        }
    }
}

/** Bars that move with the music on the row that is playing, and rest while it is paused. */
@Composable
fun PlayingBars(color: Color, modifier: Modifier = Modifier) {
    val clock = LocalGlow.current?.clock ?: rememberGlowClock(running = !holdStill(), frameMs = PAGE_FRAME_MS)
    Canvas(modifier) {
        val t = clock.time.floatValue
        val energy = clock.energy.floatValue
        val gap = size.width * 0.15f
        val bar = (size.width - 2 * gap) / 3
        for (i in 0 until 3) {
            val wave = 0.5f + 0.5f * sin(t * (5.1f + 1.3f * i) + i * 1.9f)
            val h = size.height * (0.22f + (0.28f + 0.50f * energy) * wave).coerceIn(0.18f, 1f)
            drawRoundRect(color, Offset(i * (bar + gap), size.height - h), Size(bar, h), CornerRadius(bar / 2))
        }
    }
}
