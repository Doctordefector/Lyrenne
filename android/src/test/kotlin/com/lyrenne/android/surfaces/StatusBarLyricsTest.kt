package com.lyrenne.android.surfaces

import com.lyrenne.android.lyrics.LyricsState
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.playback.Track
import com.lyrenne.desktop.lyrics.LyricLine
import com.lyrenne.desktop.lyrics.LyricWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatusBarLyricsTest {
    @Test
    fun linesEndWhereTheNextBeginsAndBlanksAreDropped() {
        val out = StatusBarLyrics.toLyricon(
            listOf(
                LyricLine(1_000, "one"),
                LyricLine(4_000, ""),
                LyricLine(9_000, "three"),
            ),
            durationMs = 12_000,
        )
        assertEquals(listOf("one", "three"), out.map { it.text })
        // "one" ends at the blank line, so the gap shows nothing
        assertEquals(1_000L, out[0].begin)
        assertEquals(4_000L, out[0].end)
        // The last line runs 5 s, capped by the song's end
        assertEquals(12_000L, out[1].end)
    }

    @Test
    fun wordTimingIsCarriedOver() {
        val words = listOf(LyricWord("Hel", 1_000, 1_300), LyricWord("lo ", 1_300, 1_800), LyricWord("you", 1_800, 2_600))
        val out = StatusBarLyrics.toLyricon(listOf(LyricLine(1_000, "Hello you", words)), durationMs = 0)
        val line = out.single()
        assertEquals(listOf("Hel", "lo ", "you"), line.words?.map { it.text })
        assertEquals(1_300L, line.words?.get(1)?.begin)
        assertEquals(1_800L, line.words?.get(1)?.end)
        // No next line and no duration: the line ends with its last word
        assertEquals(2_600L, line.end)
    }

    @Test
    fun backingVocalsBecomeTheSecondaryLine() {
        val bg = LyricLine(2_000, "(ooh)", listOf(LyricWord("(ooh)", 2_000, 2_500)))
        val out = StatusBarLyrics.toLyricon(listOf(LyricLine(1_000, "lead", background = listOf(bg))), 60_000)
        assertEquals("(ooh)", out.single().secondary)
        assertEquals(2_000L, out.single().secondaryWords?.single()?.begin)
    }

    @Test
    fun songCarriesLyricsOnlyForItsOwnTrack() {
        val track = Track("abc", "Song", "Artist", null, 180_000)
        val lines = listOf(LyricLine(1_000, "x"))
        assertEquals(1, StatusBarLyrics.songFor(track, LyricsState("abc", lines))?.lyrics?.size)
        val other = StatusBarLyrics.songFor(track, LyricsState("zzz", lines))
        assertEquals("Song", other?.name)
        assertNull(other?.lyrics)
        assertNull(StatusBarLyrics.songFor(null, LyricsState("abc", lines)))
    }

    @Test
    fun positionIsCarriedOnBetweenReportsOnlyWhilePlaying() {
        val playing = NowPlaying(isPlaying = true, positionMs = 10_000, durationMs = 10_100)
        assertEquals(10_050L, StatusBarLyrics.extrapolate(playing, reportedAtMs = 0, atMs = 50))
        // Never past the end, never more than a second on from a stale report
        assertEquals(10_100L, StatusBarLyrics.extrapolate(playing, 0, 500))
        val long = playing.copy(durationMs = 0)
        assertEquals(11_000L, StatusBarLyrics.extrapolate(long, 0, 60_000))
        assertEquals(10_000L, StatusBarLyrics.extrapolate(playing.copy(isPlaying = false), 0, 5_000))
    }
}
