package com.lyrenne.android.ui.theme

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import coil3.BitmapImage
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.min

/**
 * The cover's colours, as hues only (degrees). Brightness and saturation are always Lyrenne's, so
 * text over any cover stays legible: see design/LYRENNE_LOOK.md "Art tint".
 */
@Immutable
data class ArtHues(val hues: List<Float>) {
    val main get() = hues.firstOrNull() ?: BRONZE_HUE

    fun at(i: Int) = hues.getOrNull(i) ?: hues.getOrNull(i % hues.size.coerceAtLeast(1)) ?: BRONZE_HUE

    companion object {
        const val BRONZE_HUE = 36f
        val Bronze = ArtHues(listOf(BRONZE_HUE))
    }
}

/** The colour of a surface over this cover. One row of the spec's table per surface. */
enum class TintSurface(val saturation: Float, val value: Float) {
    Dock(0.45f, 0.22f),
    LyricsCard(0.40f, 0.30f),
    Header(0.50f, 0.34f),
    BlobA(0.75f, 0.36f),
    BlobB(0.60f, 0.30f),
    BlobC(0.45f, 0.26f),
}

fun tint(hue: Float, surface: TintSurface): Color =
    Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, surface.saturation, surface.value)))

object ArtPalette {
    private val cache = ConcurrentHashMap<String, ArtHues>()

    /**
     * Up to three hues from a 64x64 copy of the cover: a 12-bin hue histogram, each pixel
     * weighted by saturation times value so greys and blacks barely count, then the top bin and
     * the next two at least two bins away. A greyscale cover gives bronze.
     */
    fun huesOf(pixels: IntArray): ArtHues {
        val bins = FloatArray(12)
        val hsv = FloatArray(3)
        for (p in pixels) {
            android.graphics.Color.colorToHSV(p, hsv)
            // Near-greys carry a faint hue that is not the cover's colour (a silver helmet
            // reads blue); squaring saturation lets the real colour win even over a larger area
            if (hsv[1] < 0.25f || hsv[2] < 0.2f) continue
            bins[(hsv[0] / 30f).toInt().coerceIn(0, 11)] += hsv[1] * hsv[1] * hsv[2]
        }
        return pickHues(bins)
    }

    /** Pure part of [huesOf], unit tested. */
    fun pickHues(bins: FloatArray): ArtHues {
        val total = bins.sum()
        if (total <= 0f) return ArtHues.Bronze
        val chosen = mutableListOf<Int>()
        bins.indices.sortedByDescending { bins[it] }.forEach { b ->
            if (chosen.size < 3 && bins[b] > total * 0.04f &&
                chosen.none { c -> min(abs(c - b), 12 - abs(c - b)) < 2 }
            ) chosen += b
        }
        return if (chosen.isEmpty()) ArtHues.Bronze else ArtHues(chosen.map { it * 30f + 15f })
    }

    suspend fun load(context: android.content.Context, url: String?): ArtHues {
        if (url == null) return ArtHues.Bronze
        cache[url]?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val request = ImageRequest.Builder(context).data(url).size(64).allowHardware(false).build()
                val bmp = (SingletonImageLoader.get(context).execute(request).image as? BitmapImage)?.bitmap
                    ?: return@runCatching ArtHues.Bronze
                val small = Bitmap.createScaledBitmap(bmp, 64, 64, true)
                val px = IntArray(64 * 64).also { small.getPixels(it, 0, 64, 0, 0, 64, 64) }
                huesOf(px)
            }.getOrDefault(ArtHues.Bronze).also { cache[url] = it }
        }
    }
}

/** The cover's hues, loaded off the main thread, bronze until they arrive. */
@Composable
fun rememberArtHues(url: String?): ArtHues {
    val context = LocalContext.current
    var hues by remember { mutableStateOf(ArtHues.Bronze) }
    LaunchedEffect(url) { hues = ArtPalette.load(context, url) }
    return hues
}

/** A surface colour over the cover, cross-fading over 600 ms when the song changes. */
@Composable
fun animatedTint(hues: ArtHues, surface: TintSurface, index: Int = 0): Color {
    val target = tint(hues.at(index), surface)
    val c by animateColorAsState(target, tween(600), label = "tint")
    return c
}

/** For tests and logs. */
fun Color.hex() = "#%06X".format(toArgb() and 0xFFFFFF)
