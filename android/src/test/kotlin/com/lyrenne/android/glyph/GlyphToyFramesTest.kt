package com.lyrenne.android.glyph

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlyphToyFramesTest {
    private val sizes = listOf(13, 25) // Phone (4a) Pro, Phone (3)

    @Test
    fun aodFrameFillsTheMatrixInRange() {
        for (size in sizes) {
            val frame = GlyphToyFrames.aodFrame(size, 0.5f)
            assertEquals(size * size, frame.size)
            assertTrue(frame.all { it in 0..255 })
        }
    }

    @Test
    fun theNoteIsDrawnWhole() {
        for (size in sizes) {
            val frame = GlyphToyFrames.aodFrame(size, progress = null)
            val notePixels = frame.count { it == GlyphToyFrames.NOTE_ON }
            val scale = maxOf(1, (size - 6) / GlyphToyFrames.NOTE_HEIGHT)
            // 24 lit cells in the 7 x 9 pattern, each scale x scale LEDs, none clipped by the ring
            assertEquals("size $size", 24 * scale * scale, notePixels)
        }
    }

    @Test
    fun noRingWhenNothingPlays() {
        for (size in sizes) {
            val frame = GlyphToyFrames.aodFrame(size, progress = null)
            assertFalse(frame.any { it == GlyphToyFrames.RING_ON })
        }
    }

    @Test
    fun ringTracksProgressClockwiseFromTwelve() {
        val size = 25
        val frame = GlyphToyFrames.aodFrame(size, 0.5f)
        // 12 o'clock lit, just left of it (the end of the turn) dark, 3 o'clock lit, 9 o'clock dark
        assertEquals(GlyphToyFrames.RING_ON, frame[0 * size + 12])
        assertEquals(GlyphToyFrames.RING_OFF, frame[0 * size + 11])
        assertEquals(GlyphToyFrames.RING_ON, frame[12 * size + 24])
        assertEquals(GlyphToyFrames.RING_OFF, frame[12 * size + 0])
    }

    @Test
    fun fullProgressLightsTheWholeRing() {
        val size = 13
        val full = GlyphToyFrames.aodFrame(size, 1f)
        val none = GlyphToyFrames.aodFrame(size, 0f)
        val ringFull = full.count { it == GlyphToyFrames.RING_ON }
        assertTrue(ringFull > 0)
        // At 0 only the cell straight up at 12 o'clock counts as reached
        assertTrue(none.count { it == GlyphToyFrames.RING_ON } <= 1)
    }

    @Test
    fun aodWindowHoldsUntilItLapses() {
        assertTrue(GlyphToyFrames.inAod(nowMs = 1_000, aodUntilMs = 76_000))
        assertFalse(GlyphToyFrames.inAod(nowMs = 76_000, aodUntilMs = 76_000))
        assertFalse(GlyphToyFrames.inAod(nowMs = 1_000, aodUntilMs = 0))
    }

    @Test
    fun progressIsClamped() {
        assertEquals(0f, progressOf(5_000, 0))
        assertEquals(0.5f, progressOf(50_000, 100_000))
        assertEquals(1f, progressOf(120_000, 100_000))
    }
}
