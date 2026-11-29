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
 * notifications. Strip phones click with the punchiest drum hits on two zones and hold a third
 * while someone sings ([GlyphKeys]); the Phone (3) matrix shows the cover breathing with the bass
 * and a progress ring around it.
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
                // The vocal zone follows the lyrics, so they are fetched even with no screen open
                if (lights?.stripZones ?: 0 > 0) com.lyrenne.android.lyrics.LyricsRepository.request(now.track)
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
        var heardUpTo = AudioTap.audibleNowMs()
        while (scope.isActive) {
            val now = PlayerHub.state.value
            val levels = AudioTap.audible()
            val t = (System.nanoTime() - start) / 1e9f
            if (l.stripZones > 0) {
                val k = keys ?: GlyphKeys(l.stripZones).also { keys = it }
                if (now.track?.id != keysTrack) { k.reset(); keysTrack = now.track?.id }
                // Everything that reached the speaker since the last frame, so no hit falls between
                val heard = AudioTap.audibleNowMs()
                val frame = AudioTap.audibleSince(heardUpTo, heard)
                heardUpTo = heard
                val position = smoothPosition(now)
                val lyrics = com.lyrenne.android.lyrics.LyricsRepository.state.value
                val hint = if (lyrics.songId == now.track?.id && lyrics.synced && !lyrics.lines.isNullOrEmpty())
                    LyricCues.hint(lyrics.lines!!, position, lastLyricPosition) else LyricHint.Unknown
                lastLyricPosition = position
                l.showStrip(k.step(frame, System.nanoTime() / 1_000_000, hint))
            }
            if (l.matrixSize > 0 && !toyOwnsMatrix) l.showMatrix(matrixFrame(l.matrixSize, levels, now, art, t))
            delay(FRAME_MS)
        }
    }

    private var keys: GlyphKeys? = null
    private var keysTrack: String? = null
    private var lastLyricPosition = 0L
    private var reportedPosition = -1L
    private var reportedAt = 0L

    /**
     * The playback position between PlayerHub's 5 Hz reports, so word flashes land on the word.
     * The player's position is what is audible, so lyrics need no latency correction.
     */
    private fun smoothPosition(now: com.lyrenne.android.playback.NowPlaying): Long {
        val t = System.nanoTime() / 1_000_000
        if (now.positionMs != reportedPosition) { reportedPosition = now.positionMs; reportedAt = t }
        return if (now.isPlaying) reportedPosition + ((t - reportedAt) * now.speed).toLong().coerceAtMost(1000) else reportedPosition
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
