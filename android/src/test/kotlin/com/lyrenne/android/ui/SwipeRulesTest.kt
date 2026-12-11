package com.lyrenne.android.ui

import com.lyrenne.android.ui.player.swipeCommits
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeRulesTest {
    private fun commits(offset: Float, velocity: Float) = swipeCommits(offset, velocity, distance = 100f, speed = 500f)

    @Test
    fun farOrFastCarriesItOut() {
        assertTrue(commits(120f, 0f))
        assertTrue(commits(-120f, 0f))
        assertTrue(commits(20f, 900f))
        assertTrue(commits(-20f, -900f))
    }

    @Test
    fun shortSlowOrTakenBackDoesNot() {
        assertFalse(commits(40f, 100f))
        assertFalse(commits(0f, 900f))
        assertFalse(commits(300f, -900f))
        assertFalse(commits(-300f, 900f))
    }
}
