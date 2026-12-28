package com.lyrenne.android.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoudnessTest {
    private val rate = 48_000

    /** Ten seconds with a loud tenth of a second every half second. */
    private fun song(track: LoudnessTrack) {
        val chunk = rate / 50
        for (c in 0 until 500) {
            val loud = c % 25 < 5
            track.push(c * 20_000L, chunk, rate) { if (loud) 0.9f else 0.6f }
        }
    }

    @Test
    fun `follows the music as it is heard, not as it is decoded`() {
        val track = LoudnessTrack()
        song(track)   // all of it decoded before anything is heard
        val heard = (0 until 150).map { track.at(it * 66_000L) }.drop(75).filterNotNull()
        assertTrue("swing ${heard.max() - heard.min()}", heard.max() - heard.min() > 0.3f)
        assertTrue(heard.all { it in 0f..1f })
    }

    @Test
    fun `says nothing when it knows nothing about the moment`() {
        val track = LoudnessTrack()
        assertNull(track.at(0))
        song(track)
        assertNotNull(track.at(1_000_000))
        assertNull("long past the last thing filed", track.at(60_000_000))
        track.clear()
        assertNull(track.at(1_000_000))
    }

    @Test
    fun `asking twice about one moment gives one answer`() {
        val track = LoudnessTrack()
        song(track)
        assertEquals(track.at(3_000_000)!!, track.at(3_000_000)!!, 0f)
    }

    @Test
    fun `a loud flat master still swings, and silence settles to nothing`() {
        val f = LevelFollower()
        val out = (0 until 600).map { f.step(if (it % 15 < 3) 1f else 0.85f) }.takeLast(150)
        assertTrue(out.max() - out.min() > 0.3f)
        repeat(200) { f.step(0f) }
        assertEquals(0f, f.step(0f), 0.01f)
    }
}
