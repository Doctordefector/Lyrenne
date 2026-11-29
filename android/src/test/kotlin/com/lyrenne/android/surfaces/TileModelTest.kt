package com.lyrenne.android.surfaces

import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.playback.Track
import org.junit.Assert.assertEquals
import org.junit.Test

class TileModelTest {
    private val track = Track("abc", "Song", "Artist", null, 1)

    @Test
    fun litWhilePlayingWithTheTitleUnderneath() {
        assertEquals(TileModel(true, "Song", "Playing"), tileModel(NowPlaying(track, isPlaying = true, positionMs = 5)))
    }

    @Test
    fun pausedKeepsTheTitle() {
        assertEquals(TileModel(false, "Song", "Paused"), tileModel(NowPlaying(track, isPlaying = false)))
    }

    @Test
    fun emptyWhenNothingIsLoaded() {
        assertEquals(TileModel(false, null, "Nothing playing"), tileModel(NowPlaying()))
    }

    @Test
    fun positionTicksDoNotChangeTheTile() {
        val a = tileModel(NowPlaying(track, isPlaying = true, positionMs = 1_000))
        val b = tileModel(NowPlaying(track, isPlaying = true, positionMs = 1_200))
        assertEquals(a, b)
    }
}
