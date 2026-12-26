package com.lyrenne.desktop.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Deleting the wrong thing on someone's YouTube account cannot be undone, so the choice is pinned. */
class PlaylistRemovalTest {
    private val saved = "2026-12-21T10:00"

    @Test fun `own youtube playlist is deleted there`() =
        assertEquals(PlaylistRemoval.DELETE_OWN, playlistRemoval("PLx", "PLx", saved, isEditable = true))

    @Test fun `someone else's playlist is only unsaved`() =
        assertEquals(PlaylistRemoval.REMOVE_SAVED, playlistRemoval("PLx", "PLx", saved, isEditable = false))

    @Test fun `lyrenne-only and leftover rows never touch youtube`() {
        assertEquals(PlaylistRemoval.LOCAL, playlistRemoval("LP1", null, null, isEditable = true))
        assertEquals(PlaylistRemoval.LOCAL, playlistRemoval("PLx", "PLx", null, isEditable = true))
    }

    @Test fun `youtube's own playlists cannot be removed`() {
        for (id in listOf("LM", "SE", "SS", "VLLM")) assertNull(playlistRemoval(id, id, saved, isEditable = true))
    }
}
