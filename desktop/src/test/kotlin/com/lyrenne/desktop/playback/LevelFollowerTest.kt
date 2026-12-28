package com.lyrenne.desktop.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LevelFollowerTest {
    /** A beat every half second: a loud peak, then quieter until the next. */
    private fun run(gain: Float, floor: Float = 0.7f): List<Float> {
        val f = LevelFollower()
        return (0 until 600).map { f.step(gain * if (it % 15 < 3) 1f else floor) }.takeLast(150)
    }

    @Test
    fun `a loud flat master still swings with its beat`() {
        val out = run(1f, floor = 0.85f)
        assertTrue("swing ${out.max() - out.min()}", out.max() - out.min() > 0.3f)
    }

    @Test
    fun `the volume setting does not change the picture`() {
        run(1f).zip(run(0.1f)).forEach { (loud, quiet) -> assertEquals(loud, quiet, 0.02f) }
    }

    @Test
    fun `silence settles to nothing, and no input leaves 0 to 1`() {
        val f = LevelFollower()
        repeat(100) { f.step(0.8f) }
        repeat(200) { f.step(0f) }
        assertEquals(0f, f.step(0f), 0.01f)
        for (p in listOf(-1f, 5f, 0f, 1f, 0.3f)) assertTrue(f.step(p) in 0f..1f)
    }
}
