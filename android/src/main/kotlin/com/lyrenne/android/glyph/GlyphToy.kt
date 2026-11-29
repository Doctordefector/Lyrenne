package com.lyrenne.android.glyph

import android.content.Context
import com.lyrenne.android.audio.AudioTap
import com.lyrenne.android.audio.Levels
import com.lyrenne.android.playback.PlayerHub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * What the Lyrenne Glyph Toy shows, independent of Nothing's SDK. The toy service in the `nothing`
 * source set owns the SDK side (binding, the matrix connection, button events) and hands frames
 * through [show]; everything here builds without the AAR and is what the unit tests cover.
 *
 * Live: the cover breathing with the beat inside a progress ring, the same frame the app's light
 * show draws ([GlyphShow.matrixFrame]). Long-press: next song. Always-on display: a still note and
 * progress ring, redrawn only when the system asks, once a minute.
 */
class GlyphToyController(
    private val context: Context,
    private val size: Int,
    private val show: (IntArray) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var art: IntArray? = null
    @Volatile private var aodUntilMs = 0L

    /** Main thread (PlayerHub's controller lives there). */
    fun start() {
        GlyphShow.toyOwnsMatrix = true
        PlayerHub.connect(context.applicationContext)
        scope.launch {
            PlayerHub.state.distinctUntilChangedBy { it.track?.artUrl }.collect { now ->
                art = now.track?.artUrl?.let { GlyphShow.loadMatrixArt(context, it, size) }
            }
        }
        scope.launch { render() }
    }

    fun stop() {
        scope.cancel()
        GlyphShow.toyOwnsMatrix = false
    }

    /** Glyph Button long-press. Main thread. */
    fun onLongPress() {
        PlayerHub.next()
    }

    /** Once a minute while this is the always-on toy: one still frame, then nothing until the next. */
    fun onAod() {
        aodUntilMs = System.currentTimeMillis() + AOD_HOLD_MS
        val now = PlayerHub.state.value
        show(GlyphToyFrames.aodFrame(size, if (now.track == null) null else progressOf(now.positionMs, now.durationMs)))
    }

    /** The button went down: someone is looking, so leave the always-on frame for the live one. */
    fun onPress() {
        aodUntilMs = 0
    }

    private suspend fun render() {
        val start = System.nanoTime()
        while (scope.isActive) {
            if (GlyphToyFrames.inAod(System.currentTimeMillis(), aodUntilMs)) {
                delay(1_000)
                continue
            }
            val now = PlayerHub.state.value
            when {
                now.track == null -> {
                    show(GlyphToyFrames.aodFrame(size, progress = null))
                    delay(1_000)
                }
                now.isPlaying -> {
                    val t = (System.nanoTime() - start) / 1e9f
                    show(GlyphShow.matrixFrame(size, AudioTap.audible(), now, art, t))
                    delay(FRAME_MS)
                }
                else -> {
                    // Paused: the cover at rest, no beat; position only moves on a seek
                    show(GlyphShow.matrixFrame(size, Levels(), now, art, 0f))
                    delay(500)
                }
            }
        }
    }

    private companion object {
        const val FRAME_MS = 33L
        /**
         * AOD events come once a minute. If none has come for a little longer than that, the
         * phone has left the always-on display and the toy is being looked at again.
         */
        const val AOD_HOLD_MS = 75_000L
    }
}

/** Pure frame builders for the toy, matrix values 0..255 row-major like [GlyphShow.matrixFrame]. */
object GlyphToyFrames {
    /** An eighth note, 7 x 9: head bottom left, stem up the middle, flag to the right. */
    private val NOTE = arrayOf(
        "...XX..",
        "...XXX.",
        "...X.XX",
        "...X..X",
        "...X...",
        ".XXX...",
        "XXXX...",
        "XXXX...",
        ".XX....",
    )
    val NOTE_WIDTH = NOTE[0].length
    val NOTE_HEIGHT = NOTE.size

    /** Ring pixels at full brightness on the lit part, off on the rest (AOD saves every LED). */
    const val RING_ON = 255
    const val RING_OFF = 0
    const val NOTE_ON = 200

    fun inAod(nowMs: Long, aodUntilMs: Long) = nowMs < aodUntilMs

    /**
     * The always-on frame: the note in the middle, and a ring lit clockwise from 12 o'clock to the
     * song's [progress] (0..1). Null progress (nothing playing) draws the note alone.
     */
    fun aodFrame(size: Int, progress: Float?): IntArray {
        val c = (size - 1) / 2f
        // Twice the size on the 25 x 25 Phone (3) matrix, 1:1 on the 13 x 13 Phone (4a) Pro
        val scale = maxOf(1, (size - 6) / NOTE_HEIGHT)
        val left = (size - NOTE_WIDTH * scale) / 2
        val top = (size - NOTE_HEIGHT * scale) / 2
        return IntArray(size * size) { idx ->
            val x = idx % size
            val y = idx / size
            if (hypot(x - c, y - c) > c - 0.5f) {
                if (progress != null && ringAngle(x, y, c) <= progress) RING_ON else RING_OFF
            } else {
                val nx = (x - left).floorDiv(scale)
                val ny = (y - top).floorDiv(scale)
                val lit = x >= left && y >= top && ny < NOTE_HEIGHT && nx < NOTE_WIDTH && NOTE[ny][nx] == 'X'
                if (lit) NOTE_ON else 0
            }
        }
    }

    /** Clockwise fraction of a full turn from 12 o'clock, the same convention as the light show. */
    private fun ringAngle(x: Int, y: Int, c: Float): Double =
        ((atan2((x - c).toDouble(), (c - y).toDouble()) + 2 * PI) % (2 * PI)) / (2 * PI)
}

internal fun progressOf(positionMs: Long, durationMs: Long): Float =
    if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
