package com.lyrenne.android.glyph

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.scale
import com.lyrenne.android.audio.AudioTap
import com.lyrenne.android.audio.Levels
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.playback.PlayerHub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * What Lyrenne needs from a phone's back lights. The Nothing implementation lives in the
 * `nothing` source set, compiled only when the Glyph SDK has been fetched (its license forbids
 * committing the AAR), and is found by name so the rest of the app never links against it.
 */
interface GlyphLights {
    /** Connects; [onReady] runs once the lights can be driven. False when this phone has none. */
    fun connect(onReady: () -> Unit): Boolean
    /** Number of strip zones (0 on a matrix-only phone). */
    val stripZones: Int
    /** Matrix side length (0 when there is no matrix). */
    val matrixSize: Int
    /** One brightness per zone, 0..4095. */
    fun showStrip(levels: IntArray)
    /** matrixSize x matrixSize brightness values, 0..255, row-major. */
    fun showMatrix(pixels: IntArray)
    /** Hands the lights back to the system (notifications, Nothing's own effects). */
    fun release()
    fun disconnect()
}

/**
 * The light show: drives a Nothing phone's Glyphs from Lyrenne's playback at 30 fps while music
 * plays, and lets go of them the moment it pauses, so Nothing OS gets its lights back for
 * notifications. Strip phones pulse with the beat, the long strip fills with the song; the
 * Phone (3) matrix shows the cover breathing with the bass and a progress ring around it.
 */
object GlyphShow {
    private const val FRAME_MS = 33L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var lights: GlyphLights? = null
    private var loop: Job? = null
    @Volatile private var art: IntArray? = null

    /**
     * True while the Lyrenne Glyph Toy is on the matrix. A toy outranks the app matrix anyway, so
     * the show stops drawing there rather than render frames nobody sees.
     */
    @Volatile var toyOwnsMatrix = false

    fun start(context: Context) {
        if (lights != null || android.os.Build.VERSION.SDK_INT < 33) return
        val impl = runCatching {
            Class.forName("com.lyrenne.android.glyph.NothingGlyphLights")
                .getConstructor(Context::class.java)
                .newInstance(context.applicationContext) as GlyphLights
        }.getOrNull() ?: return
        if (!impl.connect { follow(context) }) return
        lights = impl
        Timber.i("Glyph lights: ${impl.stripZones} zones, matrix ${impl.matrixSize}")
    }

    fun stop() {
        loop?.cancel()
        lights?.run { release(); disconnect() }
        lights = null
    }

    private fun follow(context: Context) {
        scope.launch {
            PlayerHub.state.distinctUntilChangedBy { it.track?.id }.collect { now ->
                val size = lights?.matrixSize?.takeIf { it > 0 }
                art = if (size == null) null else now.track?.artUrl?.let { loadMatrixArt(context, it, size) }
            }
        }
        scope.launch {
            PlayerHub.state.distinctUntilChangedBy { it.isPlaying }.collect { now ->
                loop?.cancel()
                if (now.isPlaying) loop = scope.launch { render() } else lights?.release()
            }
        }
    }

    private suspend fun render() {
        val l = lights ?: return
        val start = System.nanoTime()
        while (scope.isActive) {
            val now = PlayerHub.state.value
            val levels = AudioTap.audible()
            val t = (System.nanoTime() - start) / 1e9f
            if (l.stripZones > 0) {
                meter = smoothMeter(meter, levels.bass)
                l.showStrip(stripFrame(l.stripZones, meter, now))
            }
            if (l.matrixSize > 0 && !toyOwnsMatrix) l.showMatrix(matrixFrame(l.matrixSize, levels, now, art, t))
            delay(FRAME_MS)
        }
    }

    private var meter = 0f

    /**
     * Fast up, slow down (about 0.4 s to fall), with a floor so quiet passages and noise leave the
     * meter dark. This is what stops the flicker: lights follow the music's swell, not every sample.
     */
    fun smoothMeter(previous: Float, bass: Float): Float {
        val input = if (bass < 0.15f) 0f else bass
        return if (input > previous) previous + (input - previous) * 0.6f else previous * 0.92f
    }

    /**
     * Which segments do what on each phone, found by its zone count (the GDK's channel maps). Two
     * jobs only, never all zones at once: the longest strip is the song's progress, a steady bar;
     * one other zone is a bass meter. Everything else stays dark.
     */
    data class StripLayout(val progress: IntRange, val meter: IntRange?)

    fun layoutFor(zones: Int): StripLayout = when (zones) {
        15 -> StripLayout(progress = 7..14, meter = 2..5)    // Phone (1): bottom strip D, camera ring C
        33 -> StripLayout(progress = 3..18, meter = 25..32)  // Phone (2): C1 arc, bottom strip D
        26 -> StripLayout(progress = 0..23, meter = 25..25)  // Phone (2a): long C strip, the A light
        36 -> StripLayout(progress = 0..19, meter = 20..30)  // Phone (3a): long C strip, the A strip
        6, 4 -> StripLayout(progress = 0 until zones, meter = null) // Phone (4a), (4b): one short strip
        else -> StripLayout(progress = 0 until zones * 2 / 3, meter = zones * 2 / 3 until zones)
    }

    private const val PROGRESS_LEVEL = 1600
    private const val METER_LEVEL = 3600

    /**
     * Progress fills its strip in order, the leading segment fading in as the song moves; the meter
     * fills [meter] of its segments from the start, the top one partly. Values are 0..4095.
     */
    fun stripFrame(zones: Int, meter: Float, now: NowPlaying): IntArray {
        val layout = layoutFor(zones)
        val out = IntArray(zones)
        val progress = if (now.durationMs > 0) (now.positionMs.toFloat() / now.durationMs).coerceIn(0f, 1f) else 0f
        fillBar(out, layout.progress, progress, PROGRESS_LEVEL)
        layout.meter?.let { fillBar(out, it, meter.coerceIn(0f, 1f), METER_LEVEL) }
        return out
    }

    private fun fillBar(out: IntArray, range: IntRange, fraction: Float, level: Int) {
        val n = range.count()
        val lit = fraction * n
        range.forEachIndexed { k, idx ->
            out[idx] = when {
                k + 1 <= lit -> level
                k < lit -> (level * (lit - k)).toInt()
                else -> 0
            }
        }
    }

    /** Cover art pulsing with the bass, inside a progress ring traced around the edge. */
    fun matrixFrame(size: Int, levels: Levels, now: NowPlaying, art: IntArray?, t: Float): IntArray {
        val progress = if (now.durationMs > 0) now.positionMs.toFloat() / now.durationMs else 0f
        val c = (size - 1) / 2f
        val gain = 0.45f + 0.55f * maxOf(levels.bass, levels.beat)
        return IntArray(size * size) { idx ->
            val x = idx % size
            val y = idx / size
            val r = hypot(x - c, y - c)
            if (r > c - 0.5f) {
                // Ring: lit up to the song's position, clockwise from 12 o'clock
                val a = ((atan2((x - c).toDouble(), (c - y).toDouble()) + 2 * PI) % (2 * PI)) / (2 * PI)
                if (a <= progress) 255 else 18
            } else {
                val base = art?.getOrNull(idx) ?: ((0.5f + 0.5f * kotlin.math.sin(t * 2 + r)) * 60).toInt()
                (base * gain).toInt().coerceIn(0, 255)
            }
        }
    }

    /** The cover at [url] as size x size LED brightness (0..255), contrast stretched. */
    suspend fun loadMatrixArt(context: Context, url: String, size: Int): IntArray? {
        return runCatching {
            val loader = coil3.SingletonImageLoader.get(context)
            val result = loader.execute(coil3.request.ImageRequest.Builder(context).data(url).build())
            val bmp = (result.image as? coil3.BitmapImage)?.bitmap ?: return null
            luminance(bmp.copy(Bitmap.Config.ARGB_8888, false).scale(size, size))
        }.getOrNull()
    }

    private fun luminance(bmp: Bitmap): IntArray {
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        return IntArray(px.size) {
            val p = px[it]
            val lum = 0.299f * ((p shr 16) and 255) + 0.587f * ((p shr 8) and 255) + 0.114f * (p and 255)
            // Stretch contrast: LEDs read mid-greys as "off"
            ((lum / 255f).let { v -> v * v * (3 - 2 * v) } * 255).toInt()
        }
    }
}
