package com.lyrenne.android.art

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/**
 * The square cut out of a picture for a playlist cover: desktop's `CoverCrop`, the same rules. The
 * centre is a fraction of the picture's size.
 */
data class CoverCrop(val zoom: Float = 1f, val centerX: Float = 0.5f, val centerY: Float = 0.5f) {

    /** The square's side in picture pixels: the whole short edge at zoom 1. */
    fun side(width: Int, height: Int): Float = minOf(width, height) / zoom

    fun left(width: Int, height: Int): Float = centerX * width - side(width, height) / 2
    fun top(width: Int, height: Int): Float = centerY * height - side(width, height) / 2

    /** Moved by a drag of [dx], [dy] on a preview [viewSize] wide. The picture follows the finger. */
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

/** Reading a picked picture and writing the finished cover. Both are slow: keep them off the main thread. */
object CoverPicture {
    private const val WORKING_EDGE = 2048
    private const val COVER_EDGE = 1080
    private const val MIN_COVER_EDGE = 512

    /** YouTube's documented limit for a custom thumbnail. */
    private const val MAX_COVER_BYTES = 2 * 1024 * 1024

    /** The picture, upright and shrunk while decoding, so a 200 megapixel photo never lands in memory whole. */
    fun read(resolver: ContentResolver, uri: Uri): Bitmap =
        if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE // a software canvas cannot draw a hardware bitmap
                val scale = minOf(1f, WORKING_EDGE / maxOf(info.size.width, info.size.height).toFloat())
                decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1), (info.size.height * scale).roundToInt().coerceAtLeast(1))
            }
        } else readLegacy(resolver, uri)

    // Android 8: BitmapFactory ignores the photo's rotation, so it is applied here
    private fun readLegacy(resolver: ContentResolver, uri: Uri): Bitmap {
        fun open() = checkNotNull(resolver.openInputStream(uri)) { "The picture is gone" }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > WORKING_EDGE) sample *= 2
        val raw = checkNotNull(open().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }) { "Not a picture" }
        val turn = when (open().use { ExifInterface(it) }.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return raw
        }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(turn) }, true)
    }

    /** The cropped cover as a JPEG, small enough for YouTube to take. */
    fun encode(picture: Bitmap, crop: CoverCrop): ByteArray {
        val side = crop.side(picture.width, picture.height)
        val edge = side.roundToInt().coerceIn(MIN_COVER_EDGE, COVER_EDGE)
        val cover = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
        Canvas(cover).apply {
            drawColor(Color.BLACK) // a JPEG has no transparency
            scale(edge / side, edge / side)
            translate(-crop.left(picture.width, picture.height), -crop.top(picture.width, picture.height))
            drawBitmap(picture, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        var out = ByteArray(0)
        for (quality in intArrayOf(92, 80, 60)) {
            out = ByteArrayOutputStream().also { cover.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
            if (out.size <= MAX_COVER_BYTES) break
        }
        return out
    }
}
