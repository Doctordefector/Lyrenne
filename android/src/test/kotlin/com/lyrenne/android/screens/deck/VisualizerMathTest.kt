package com.lyrenne.android.screens.deck

import com.lyrenne.android.audio.Levels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualizerMathTest {
    @Test
    fun oneHeightPerBarInRange() {
        for (count in listOf(1, 2, 7, 31, 41)) {
            val bars = VisualizerMath.bars(count, Levels(1f, 1f, 1f, 1f), t = 1.3f)
            assertEquals(count, bars.size)
            assertTrue(bars.all { it in 0f..1f })
        }
    }

    @Test
    fun silenceIsFlat() {
        assertTrue(VisualizerMath.bars(31, Levels(), t = 2f).all { it == 0f })
    }

    @Test
    fun bassLiftsTheMiddleTrebleTheEdges() {
        val bass = VisualizerMath.bars(31, Levels(bass = 1f), t = 0f)
        assertTrue(bass[15] > bass[0])
        val treble = VisualizerMath.bars(31, Levels(treble = 1f), t = 0f)
        assertTrue(treble[0] > treble[15])
    }

    @Test
    fun barsRiseFastAndFallSlowly() {
        val current = floatArrayOf(0f, 1f)
        VisualizerMath.smooth(current, floatArrayOf(1f, 0f))
        val rise = current[0]
        val fall = 1f - current[1]
        assertTrue(rise > fall)
        assertTrue(rise > 0f && fall > 0f)
    }
}
