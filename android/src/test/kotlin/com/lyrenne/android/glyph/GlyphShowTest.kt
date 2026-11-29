package com.lyrenne.android.glyph

import com.lyrenne.android.audio.Levels
import com.lyrenne.android.playback.NowPlaying
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlyphShowTest {
    private val halfway = NowPlaying(positionMs = 50_000, durationMs = 100_000, isPlaying = true)

    @Test
    fun matrixRingTracksProgress() {
        val size = 25
        val frame = GlyphShow.matrixFrame(size, Levels(), halfway, art = null, t = 0f)
        assertEquals(size * size, frame.size)
        assertTrue(frame.all { it in 0..255 })
        assertEquals(255, frame[0 * size + 12])
        assertEquals(18, frame[0 * size + 11])
    }
}
