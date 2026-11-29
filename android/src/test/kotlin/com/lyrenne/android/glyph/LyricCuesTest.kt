package com.lyrenne.android.glyph

import com.lyrenne.desktop.lyrics.LyricLine
import com.lyrenne.desktop.lyrics.LyricWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricCuesTest {
    private val wordTimed = listOf(
        LyricLine(1000, "hello world", words = listOf(LyricWord("hello", 1000, 1400), LyricWord("world", 1600, 2200))),
        LyricLine(6000, "again", words = listOf(LyricWord("again", 6000, 6500))),
    )
    private val lineTimed = listOf(LyricLine(1000, "first line"), LyricLine(4000, "♪"), LyricLine(9000, "second line"))

    @Test
    fun wordTimedLyricsFlashOnEachWordAndHoldThroughIt() {
        // Cues run LEAD_MS early: "world" at 1600 counts from 1480
        val start = LyricCues.hint(wordTimed, 1500, 1460) as LyricHint.Singing
        assertTrue(start.wordStart)
        assertEquals(true, start.inWord)
        val between = LyricCues.hint(wordTimed, 1300, 1270) as LyricHint.Singing
        assertEquals(false, between.inWord)
        assertEquals(false, between.wordStart)
    }

    @Test
    fun afterALineEndsItIsInstrumentalUntilTheNext() {
        assertEquals(LyricHint.Instrumental, LyricCues.hint(wordTimed, 3000, 2960))
        assertEquals(LyricHint.Instrumental, LyricCues.hint(wordTimed, 500, 460))
    }

    @Test
    fun lineTimedLyricsLeaveTheSyllablesToTheAudio() {
        val h = LyricCues.hint(lineTimed, 2000, 1960) as LyricHint.Singing
        assertEquals(null, h.inWord)
        // A music-note line is a break
        assertEquals(LyricHint.Instrumental, LyricCues.hint(lineTimed, 5000, 4960))
    }

    @Test
    fun aLastLineDoesNotLastForever() {
        assertEquals(LyricHint.Instrumental, LyricCues.hint(lineTimed, 9000 + LyricCues.MAX_LINE_MS + 500, 9000 + LyricCues.MAX_LINE_MS + 460))
    }

    @Test
    fun plainLyricsSayNothing() {
        assertEquals(LyricHint.Unknown, LyricCues.hint(listOf(LyricLine(-1, "no timing")), 1000, 960))
        assertEquals(LyricHint.Unknown, LyricCues.hint(emptyList(), 1000, 960))
    }
}
