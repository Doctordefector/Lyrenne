package com.lyrenne.android.glyph

import com.lyrenne.android.audio.Levels
import com.lyrenne.android.playback.NowPlaying
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlyphShowTest {
    private val halfway = NowPlaying(positionMs = 50_000, durationMs = 100_000, isPlaying = true)

    @Test
    fun stripHasOneLevelPerZoneInRange() {
        for (zones in listOf(4, 6, 15, 26, 33, 36)) {
            val frame = GlyphShow.stripFrame(zones, Levels(1f, 1f, 1f, 1f), halfway)
            assertEquals(zones, frame.size)
            assertTrue(frame.all { it in 0..4095 })
        }
    }

    @Test
    fun bassZonesFollowTheBeat() {
        val quiet = GlyphShow.stripFrame(36, Levels(), halfway)
        val loud = GlyphShow.stripFrame(36, Levels(bass = 1f, beat = 1f), halfway)
        assertEquals(0, quiet[0])
        assertEquals(4095, loud[0])
    }

    @Test
    fun progressThirdFillsWithTheSong() {
        val frame = GlyphShow.stripFrame(36, Levels(), halfway)
        val progressZones = frame.drop(25)
        // Halfway through: the first half of the progress zones lit, the rest dim
        assertTrue(progressZones.first() > progressZones.last())
    }

    @Test
    fun matrixRingTracksProgress() {
        val size = 25
        val frame = GlyphShow.matrixFrame(size, Levels(), halfway, art = null, t = 0f)
        assertEquals(size * size, frame.size)
        assertTrue(frame.all { it in 0..255 })
        // 12 o'clock is lit (start of the song), just left of it is not (end of the song)
        assertEquals(255, frame[0 * size + 12])
        assertEquals(18, frame[0 * size + 11])
    }
}
