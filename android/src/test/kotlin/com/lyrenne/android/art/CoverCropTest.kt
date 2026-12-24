package com.lyrenne.android.art

import org.junit.Assert.assertEquals
import org.junit.Test

/** Desktop's CoverCropTest: the square never leaves the picture. */
class CoverCropTest {
    private val w = 400
    private val h = 200

    @Test fun `starts on the centre square`() {
        val c = CoverCrop()
        assertEquals(200f, c.side(w, h)); assertEquals(100f, c.left(w, h)); assertEquals(0f, c.top(w, h))
    }

    @Test fun `the picture follows the finger and stops at its edges`() {
        assertEquals(80f, CoverCrop().panned(10f, 0f, 100f, w, h).left(w, h), 0.01f)
        assertEquals(0f, CoverCrop().panned(9999f, 9999f, 100f, w, h).left(w, h), 0.01f)
        assertEquals(200f, CoverCrop().panned(-9999f, 0f, 100f, w, h).left(w, h), 0.01f)
    }

    @Test fun `zooming out in a corner comes back inside`() {
        val out = CoverCrop().zoomed(4f, w, h).panned(9999f, 9999f, 100f, w, h).zoomed(0.1f, w, h)
        assertEquals(1f, out.zoom)
        assertEquals(0f, out.left(w, h), 0.01f); assertEquals(0f, out.top(w, h), 0.01f)
    }
}
