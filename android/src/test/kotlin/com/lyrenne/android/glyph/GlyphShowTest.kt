package com.lyrenne.android.glyph

import com.lyrenne.android.audio.Levels
import com.lyrenne.android.playback.NowPlaying
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlyphShowTest {
    private val halfway = NowPlaying(positionMs = 50_000, durationMs = 100_000, isPlaying = true)

    private fun lit(frame: IntArray, keys: GlyphKeys) = keys.keys.indices.filter { k -> keys.keys[k].any { frame[it] > 0 } }

    @Test
    fun everyPhoneGetsThreeKeysCoveringValidSegments() {
        for (zones in listOf(4, 6, 15, 26, 33, 36)) {
            val keys = GlyphKeys(zones)
            assertEquals(3, keys.keys.size)
            assertTrue(keys.keys.all { r -> !r.isEmpty() && r.first >= 0 && r.last < zones })
        }
    }

    @Test
    fun aBassHitStrikesTheBassKeyAlone() {
        val g = GlyphKeys(36)
        g.step(Levels(), 0)
        val f = g.step(Levels(bass = 0.9f), 33)
        assertEquals(listOf(0), lit(f, g))
        assertTrue(f.slice(0..19).all { it == 4095 })
    }

    @Test
    fun neverTwoKeysAtOnce() {
        val g = GlyphKeys(36)
        var t = 0L
        val pattern = listOf(Levels(), Levels(bass = 0.9f), Levels(), Levels(mid = 0.9f), Levels(), Levels(treble = 0.9f),
            Levels(bass = 0.9f, mid = 0.9f, treble = 0.9f), Levels(), Levels(mid = 0.95f, treble = 0.8f))
        repeat(40) { i ->
            val f = g.step(pattern[i % pattern.size], t)
            assertTrue("frame $i lit ${lit(f, g)}", lit(f, g).size <= 1)
            t += 33
        }
    }

    @Test
    fun aNewHitHandsTheLightOverAtOnce() {
        val g = GlyphKeys(36)
        g.step(Levels(), 0)
        g.step(Levels(bass = 0.9f), 33)
        val f = g.step(Levels(bass = 0.9f, mid = 0.9f), 66)
        assertEquals(listOf(1), lit(f, g))
    }

    @Test
    fun aShortHitReleasesQuickly() {
        val g = GlyphKeys(36)
        g.step(Levels(), 0)
        g.step(Levels(bass = 0.9f), 33)
        var t = 66L
        var f = IntArray(36)
        repeat(8) { f = g.step(Levels(), t); t += 33 } // about 260 ms of silence
        assertTrue(lit(f, g).isEmpty())
    }

    @Test
    fun aLongNoteHoldsItsKeyDown() {
        val g = GlyphKeys(36)
        g.step(Levels(), 0)
        g.step(Levels(mid = 0.9f), 33)
        var t = 66L
        var f = IntArray(36)
        repeat(15) { f = g.step(Levels(mid = 0.88f), t); t += 33 } // half a second still ringing
        assertEquals(listOf(1), lit(f, g))
    }

    @Test
    fun loudButSteadyMusicDoesNotRetrigger() {
        val g = GlyphKeys(36)
        g.step(Levels(), 0)
        g.step(Levels(treble = 0.5f), 33)
        var t = 66L
        var f = IntArray(36)
        // Treble stays at 0.5: below the sustain level, no new rise, so the key releases
        repeat(10) { f = g.step(Levels(treble = 0.5f), t); t += 33 }
        assertTrue(lit(f, g).isEmpty())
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
