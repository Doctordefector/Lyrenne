package com.lyrenne.android.ui

import com.lyrenne.android.ui.screens.greeting
import com.lyrenne.android.ui.theme.ArtHues
import com.lyrenne.android.ui.theme.ArtPalette
import org.junit.Assert.assertEquals
import org.junit.Test

class ArtHuesTest {
    @Test
    fun greyCoverFallsBackToBronze() {
        assertEquals(ArtHues.Bronze, ArtPalette.pickHues(FloatArray(12)))
    }

    @Test
    fun picksTopBinThenOnesAtLeastTwoBinsAway() {
        val bins = FloatArray(12).also {
            it[0] = 10f // red, the strongest
            it[1] = 9f  // orange, too close to red: skipped
            it[6] = 5f  // cyan
            it[11] = 4f // magenta, next to red across the wrap: skipped
            it[4] = 3f  // green
        }
        assertEquals(listOf(15f, 195f, 135f), ArtPalette.pickHues(bins).hues)
    }

    @Test
    fun ignoresSpecksUnderFourPercent() {
        val bins = FloatArray(12).also { it[3] = 100f; it[8] = 1f }
        assertEquals(listOf(105f), ArtPalette.pickHues(bins).hues)
    }

    @Test
    fun greetingFollowsTheClock() {
        assertEquals("Good morning", greeting(8))
        assertEquals("Good afternoon", greeting(14))
        assertEquals("Good evening", greeting(20))
        assertEquals("Up late", greeting(2))
    }
}
