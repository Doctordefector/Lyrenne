package com.lyrenne.android.surfaces

import com.lyrenne.android.lyrics.LyricsState
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.playback.Track
import com.lyrenne.desktop.lyrics.LyricLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveLyricsTest {
    private val track = Track("abc", "Song", "Artist", null, 200_000)
    private val lyrics = LyricsState(
        "abc",
        listOf(
            LyricLine(10_000, "first line"),
            LyricLine(20_000, "  "),
            LyricLine(30_000, "third line"),
        ),
    )

    private fun at(ms: Long, playing: Boolean = true) =
        NowPlaying(track = track, isPlaying = playing, positionMs = ms, durationMs = 200_000)

    @Test
    fun theSameLineAcrossPositionTicksIsTheSameValue() {
        // Every 200 ms report inside one line must compare equal, or the notification would be
        // reposted five times a second
        val a = LiveLyrics.liveLineOf(at(10_200), lyrics)
        val b = LiveLyrics.liveLineOf(at(14_800), lyrics)
        assertEquals(a, b)
        assertEquals("first line", a?.text)
    }

    @Test
    fun aNewLineIsANewValue() {
        val a = LiveLyrics.liveLineOf(at(29_000), lyrics)
        val b = LiveLyrics.liveLineOf(at(30_100), lyrics)
        assertNotEquals(a, b)
        assertEquals("third line", b?.text)
    }

    @Test
    fun beforeTheFirstLineShowsTheArtist() {
        val line = LiveLyrics.liveLineOf(at(1_000), lyrics)
        assertEquals(-1, line?.index)
        assertEquals("Artist", line?.text)
        assertEquals("Song", line?.title)
    }

    @Test
    fun anInstrumentalGapShowsANote() {
        assertEquals("♪", LiveLyrics.liveLineOf(at(25_000), lyrics)?.text)
    }

    @Test
    fun nothingWhilePaused() {
        assertNull(LiveLyrics.liveLineOf(at(15_000, playing = false), lyrics))
    }

    @Test
    fun nothingWithoutSyncedLyricsForThisSong() {
        assertNull(LiveLyrics.liveLineOf(at(15_000), LyricsState("other", lyrics.lines)))
        assertNull(LiveLyrics.liveLineOf(at(15_000), LyricsState("abc", null, loading = true)))
        assertNull(LiveLyrics.liveLineOf(at(15_000), LyricsState("abc", emptyList())))
        assertNull(LiveLyrics.liveLineOf(NowPlaying(isPlaying = true), lyrics))
    }
}
