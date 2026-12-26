package com.lyrenne.desktop.art

import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.math.roundToInt

/** The square cut out of a picture for a playlist cover. The centre is a fraction of the picture's size. */
data class CoverCrop(val zoom: Float = 1f, val centerX: Float = 0.5f, val centerY: Float = 0.5f) {

    /** The square's side in picture pixels: the whole short edge at zoom 1. */
    fun side(width: Int, height: Int): Float = minOf(width, height) / zoom

    fun left(width: Int, height: Int): Float = centerX * width - side(width, height) / 2
    fun top(width: Int, height: Int): Float = centerY * height - side(width, height) / 2

    /** Moved by a drag of [dx], [dy] on a preview [viewSize] wide. The picture follows the pointer. */
    fun panned(dx: Float, dy: Float, viewSize: Float, width: Int, height: Int): CoverCrop {
        val perPixel = side(width, height) / viewSize
        return copy(centerX = centerX - dx * perPixel / width, centerY = centerY - dy * perPixel / height).inside(width, height)
    }

    fun zoomed(to: Float, width: Int, height: Int): CoverCrop = copy(zoom = to.coerceIn(1f, MAX_ZOOM)).inside(width, height)

    /** Pushed back so the square never leaves the picture. */
    private fun inside(width: Int, height: Int): CoverCrop {
        val halfX = side(width, height) / 2 / width
        val halfY = side(width, height) / 2 / height
        return copy(
            centerX = if (halfX >= 0.5f) 0.5f else centerX.coerceIn(halfX, 1 - halfX),
            centerY = if (halfY >= 0.5f) 0.5f else centerY.coerceIn(halfY, 1 - halfY),
        )
    }

    companion object {
        const val MAX_ZOOM = 4f
    }
}

/** Reading a picked picture and writing the finished cover. Both are slow enough to keep off the UI thread. */
object CoverPicture {
    val EXTENSIONS = arrayOf("jpg", "jpeg", "png", "webp", "bmp", "gif")

    private const val MAX_FILE_BYTES = 60L * 1024 * 1024
    private const val MAX_PIXELS = 120_000_000L
    private const val WORKING_EDGE = 2048
    private const val COVER_EDGE = 1080
    private const val MIN_COVER_EDGE = 512
    /** YouTube's documented limit for a custom thumbnail. */
    const val MAX_COVER_BYTES = 2 * 1024 * 1024

    private val SMOOTH = FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR)

    /** The picture, shrunk to what a cover needs. Throws with a message fit to show. */
    fun read(file: File): Image {
        require(file.length() <= MAX_FILE_BYTES) { "That picture is too big. Pick one under 60 MB." }
        return decode(file.readBytes())
    }

    fun decode(bytes: ByteArray): Image {
        // The size comes from the header, before a huge picture is unpacked into memory
        val pixels = try {
            Data.makeFromBytes(bytes).use { data -> Codec.makeFromData(data).use { it.width.toLong() * it.height } }
        } catch (e: Exception) {
            throw IllegalArgumentException("Lyrenne can't read that file. Pick a JPG, PNG, WebP, GIF or BMP picture.", e)
        }
        require(pixels <= MAX_PIXELS) { "That picture is too big. Pick one under 120 megapixels." }
        val full = Image.makeFromEncoded(bytes)
        val scale = minOf(1f, WORKING_EDGE / maxOf(full.width, full.height).toFloat())
        val w = (full.width * scale).roundToInt().coerceAtLeast(1)
        val h = (full.height * scale).roundToInt().coerceAtLeast(1)
        return full.use { draw(it, Rect.makeWH(it.width.toFloat(), it.height.toFloat()), w, h) }
    }

    /** The cropped cover as a JPEG, small enough for YouTube to take. */
    fun encode(picture: Image, crop: CoverCrop): ByteArray {
        val side = crop.side(picture.width, picture.height)
        val edge = side.roundToInt().coerceIn(MIN_COVER_EDGE, COVER_EDGE)
        val from = Rect.makeXYWH(crop.left(picture.width, picture.height), crop.top(picture.width, picture.height), side, side)
        return draw(picture, from, edge, edge).use { cover ->
            var last = ByteArray(0)
            for (quality in intArrayOf(92, 80, 60)) {
                last = checkNotNull(cover.encodeToData(EncodedImageFormat.JPEG, quality)) { "Couldn't save that picture." }
                    .use { it.bytes }
                if (last.size <= MAX_COVER_BYTES) break
            }
            last
        }
    }

    private fun draw(image: Image, from: Rect, w: Int, h: Int): Image =
        Surface.makeRasterN32Premul(w, h).use { surface ->
            surface.canvas.clear(0xFF000000.toInt()) // a JPEG has no transparency
            surface.canvas.drawImageRect(image, from, Rect.makeWH(w.toFloat(), h.toFloat()), SMOOTH, null, true)
            surface.makeImageSnapshot()
        }
}
