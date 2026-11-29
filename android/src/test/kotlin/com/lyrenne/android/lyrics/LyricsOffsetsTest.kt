package com.lyrenne.android.lyrics

import com.lyrenne.desktop.lyrics.LyricLine
import com.lyrenne.desktop.lyrics.LyricWord
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsOffsetsTest {
    private val lines = listOf(
        LyricLine(1000, "one", words = listOf(LyricWord("one", 1000, 1400)), background = listOf(LyricLine(1200, "(oh)"))),
        LyricLine(3000, "two"),
    )

    @Test
    fun positiveBringsLinesWordsAndBackingVocalsSooner() {
        val s = LyricsOffsets.shift(lines, 500)
        assertEquals(500L, s[0].timeMs)
        assertEquals(500L, s[0].words!!.single().startMs)
        assertEquals(900L, s[0].words!!.single().endMs)
        assertEquals(700L, s[0].background.single().timeMs)
        assertEquals(2500L, s[1].timeMs)
    }

    @Test
    fun negativeHoldsThemBackAndNothingGoesBelowZero() {
        assertEquals(3750L, LyricsOffsets.shift(lines, -750)[1].timeMs)
        assertEquals(0L, LyricsOffsets.shift(lines, 2000)[0].timeMs)
    }

    @Test
    fun plainLyricsAreNeverMoved() {
        val plain = listOf(LyricLine(-1, "no timing"))
        assertEquals(plain, LyricsOffsets.shift(plain, 1000))
    }

    @Test
    fun saidInWordsNotSigns() {
        assertEquals("In time", LyricsOffsets.describe(0))
        assertEquals("0.5 s earlier", LyricsOffsets.describe(500))
        assertEquals("1.25 s later", LyricsOffsets.describe(-1250))
        assertEquals("2 s earlier", LyricsOffsets.describe(2000))
    }
}
