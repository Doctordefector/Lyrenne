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
            val frame = GlyphShow.stripFrame(zones, 1f, halfway)
            assertEquals(zones, frame.size)
            assertTrue(frame.all { it in 0..4095 })
        }
    }

    @Test
    fun phone3aUsesTwoZonesAndLeavesBDark() {
        val frame = GlyphShow.stripFrame(36, 1f, halfway)
        // C (0..19): half lit for half the song
        assertTrue(frame.slice(0..9).all { it > 0 })
        assertTrue(frame.slice(10..19).all { it == 0 })
        // A (20..30): full meter
        assertTrue(frame.slice(20..30).all { it > 0 })
        // B (31..35): never used
        assertTrue(frame.slice(31..35).all { it == 0 })
    }

    @Test
    fun quietMusicLeavesTheMeterDark() {
        val frame = GlyphShow.stripFrame(36, 0f, halfway)
        assertTrue(frame.slice(20..30).all { it == 0 })
    }

    @Test
    fun meterRisesFastAndFallsSlowly() {
        var m = 0f
        m = GlyphShow.smoothMeter(m, 1f)
        assertTrue(m >= 0.6f)
        val peak = m
        m = GlyphShow.smoothMeter(m, 0f)
        assertTrue(m in peak * 0.9f..peak) // one frame later it has barely dropped: no flicker
        repeat(30) { m = GlyphShow.smoothMeter(m, 0f) }
        assertTrue(m < 0.1f)
    }

    @Test
    fun noiseBelowTheFloorDoesNotLightAnything() {
        assertEquals(0f, GlyphShow.smoothMeter(0f, 0.1f))
    }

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
