package com.lyrenne.desktop.art

import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the crop square shows is what must be saved, and it must never leave the picture. */
class CoverCropTest {
    private val w = 400
    private val h = 200

    /** Left half red, right half blue. */
    private fun picture(width: Int = w, height: Int = h): Image = Surface.makeRasterN32Premul(width, height).use { s ->
        s.canvas.clear(0xFFFF0000.toInt())
        s.canvas.drawRect(Rect.makeXYWH(width / 2f, 0f, width / 2f, height.toFloat()), Paint().apply { color = 0xFF0000FF.toInt() })
        s.makeImageSnapshot()
    }

    private fun Image.png() = encodeToData(EncodedImageFormat.PNG)!!.bytes

    @Test fun `starts on the centre square`() {
        val c = CoverCrop()
        assertEquals(200f, c.side(w, h)); assertEquals(100f, c.left(w, h)); assertEquals(0f, c.top(w, h))
    }

    @Test fun `the picture follows the pointer and stops at its edges`() {
        // 200 picture pixels across a 100 px view: 10 px of drag is 20 px of picture
        assertEquals(80f, CoverCrop().panned(10f, 0f, 100f, w, h).left(w, h), 0.01f)
        assertEquals(0f, CoverCrop().panned(9999f, 9999f, 100f, w, h).left(w, h), 0.01f)
        assertEquals(200f, CoverCrop().panned(-9999f, 0f, 100f, w, h).left(w, h), 0.01f)
    }

    @Test fun `zooming out in a corner comes back inside`() {
        val corner = CoverCrop().zoomed(4f, w, h).panned(9999f, 9999f, 100f, w, h)
        assertEquals(0f, corner.top(w, h), 0.01f)
        val out = corner.zoomed(0.1f, w, h)
        assertEquals(1f, out.zoom)
        assertEquals(0f, out.left(w, h), 0.01f); assertEquals(0f, out.top(w, h), 0.01f)
    }

    @Test fun `the saved cover is the square that was shown`() {
        val left = CoverCrop().panned(9999f, 0f, 100f, w, h)
        val jpeg = CoverPicture.encode(CoverPicture.decode(picture().png()), left)
        assertEquals(0xFF.toByte(), jpeg[0]); assertEquals(0xD8.toByte(), jpeg[1])
        val cover = Image.makeFromEncoded(jpeg)
        assertEquals(cover.width, cover.height)
        val color = Bitmap.makeFromImage(cover).getColor(cover.width * 9 / 10, cover.height / 2)
        assertTrue("expected red", (color shr 16 and 0xFF) > 200 && (color and 0xFF) < 60)
    }

    @Test fun `big pictures are shrunk and covers stay under YouTube's limit`() {
        val read = CoverPicture.decode(picture(5000, 3000).png())
        assertEquals(2048, read.width)
        assertTrue(CoverPicture.encode(read, CoverCrop()).size <= CoverPicture.MAX_COVER_BYTES)
    }

    @Test fun `a file that is no picture says so`() {
        val e = assertThrows(IllegalArgumentException::class.java) { CoverPicture.decode("hello".toByteArray()) }
        assertTrue(e.message!!.contains("can't read"))
    }
}
