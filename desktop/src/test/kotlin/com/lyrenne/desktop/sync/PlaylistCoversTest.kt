package com.lyrenne.desktop.sync

import com.lyrenne.desktop.db.Playlist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistCoversTest {
    private fun row(id: String, browseId: String?, editable: Long = 1, saved: String? = "2026-12-24T10:00") =
        Playlist(id, "n", browseId, null, null, editable, saved, null, null)

    @Test fun `only the user's own playlists take a cover`() {
        assertTrue(PlaylistCovers.canEdit(row("PLx", "PLx")))
        assertTrue(PlaylistCovers.canEdit(row("LP1", null, saved = null)))
        assertFalse(PlaylistCovers.canEdit(row("PLx", "PLx", editable = 0)))
        assertFalse(PlaylistCovers.canEdit(row("PLx", "PLx", saved = null)))
        assertFalse(PlaylistCovers.canEdit(row("LM", "LM")))
    }

    @Test fun `a stored name cannot point outside the covers folder`() {
        assertNull(PlaylistCovers.art("cover:../credentials.jpg"))
        assertNull(PlaylistCovers.art("cover:gone.jpg"))
        assertFalse(PlaylistCovers.isCoverFile("credentials.json"))
    }

    @Test fun `urls pass through and local covers stay out of other clients`() {
        assertEquals("https://x/y", PlaylistCovers.art("https://x/y"))
        assertEquals("https://x/y", PlaylistCovers.webUrl("https://x/y"))
        assertNull(PlaylistCovers.webUrl("cover:a.jpg"))
    }

    @Test fun `a chosen cover is told from one made of songs`() {
        assertTrue(PlaylistCovers.isCustom("cover:a.jpg"))
        assertTrue(PlaylistCovers.isCustom("https://yt3.googleusercontent.com/studio_square_thumbnail/abc=s576"))
        assertFalse(PlaylistCovers.isCustom("https://yt3.googleusercontent.com/abc=s576"))
        assertFalse(PlaylistCovers.isCustom(null))
    }

    @Test fun `a cover's signed link is left whole, a video still is not`() {
        val cover = "https://i.ytimg.com/pl_c/PLx/studio_square_thumbnail.jpg?sqp=a&rs=b"
        assertEquals(cover, com.lyrenne.desktop.ui.components.squareCropFriendly(cover))
        assertEquals("https://i.ytimg.com/vi/x/mqdefault.jpg",
            com.lyrenne.desktop.ui.components.squareCropFriendly("https://i.ytimg.com/vi/x/hqdefault.jpg?sqp=a"))
    }
}
