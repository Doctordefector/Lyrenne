package com.lyrenne.android.library

import com.lyrenne.android.art.ArtUrl
import com.lyrenne.android.library.PlaylistCovers.Changed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistCoversTest {
    private val signed = "https://i.ytimg.com/pl_c/PLx/studio_square_thumbnail.jpg?sqp=abc&rs=def"

    @Test fun `a fresh change wins over YouTube's listing, then YouTube is believed again`() {
        val changed = mapOf("PLx" to Changed(signed, at = 1_000))
        assertEquals(signed, PlaylistCovers.shown("PLx", "old", changed, now = 60_000))
        assertEquals("old", PlaylistCovers.shown("PLx", "old", changed, now = 200_000))
        assertEquals("old", PlaylistCovers.shown("PLy", "old", changed, now = 60_000))
    }

    @Test fun `only a chosen cover can be removed, and its signed link is never rewritten`() {
        assertTrue(PlaylistCovers.isCustom(signed))
        assertFalse(PlaylistCovers.isCustom("https://yt3.googleusercontent.com/x=w544-h544"))
        assertFalse(PlaylistCovers.isCustom(null))
        assertEquals(signed, ArtUrl.sized(signed, 1200))
    }
}
