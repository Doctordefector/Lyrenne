package com.lyrenne.desktop.ui

import com.lyrenne.desktop.ui.screens.HOME_SHELF_LIMIT
import com.lyrenne.desktop.ui.screens.LibraryTab
import com.lyrenne.desktop.ui.screens.SortMode
import com.lyrenne.desktop.ui.screens.foldedShelfCount
import com.lyrenne.desktop.ui.screens.showOwnQuickPicks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules behind the slimmer Library tabs and the folded Home page. */
class DeclutterTest {
    @Test
    fun `library opens on liked, playlists and downloads, with the rest under More`() {
        assertEquals(listOf(LibraryTab.Liked, LibraryTab.Playlists, LibraryTab.Downloads), LibraryTab.primary)
        assertEquals(LibraryTab.entries.toSet(), (LibraryTab.primary + LibraryTab.more).toSet())
        assertTrue(LibraryTab.primary.intersect(LibraryTab.more.toSet()).isEmpty())
    }

    @Test
    fun `the saved tab is restored and anything else opens Liked`() {
        LibraryTab.entries.forEach { assertEquals(it, LibraryTab.fromPref(it.name)) }
        assertEquals(LibraryTab.Liked, LibraryTab.fromPref(null))
        assertEquals(LibraryTab.Liked, LibraryTab.fromPref(""))
        assertEquals(LibraryTab.Liked, LibraryTab.fromPref("Podcasts"))
    }

    @Test
    fun `liked sorts the way all songs does`() {
        assertEquals(SortMode.forTab(LibraryTab.Songs), SortMode.forTab(LibraryTab.Liked))
        assertTrue(SortMode.forTab(LibraryTab.Liked).isNotEmpty())
    }

    @Test
    fun `our quick picks stand in only when the feed has none`() {
        assertTrue(showOwnQuickPicks(emptyList()))
        assertTrue(showOwnQuickPicks(listOf("Chill Out", "Trending")))
        assertFalse(showOwnQuickPicks(listOf("Chill Out", "Quick picks")))
        assertFalse(showOwnQuickPicks(listOf(" quick Picks ")))
    }

    @Test
    fun `home folds to the shelf limit, counting our own shelf`() {
        assertEquals(HOME_SHELF_LIMIT, foldedShelfCount(feedShelves = 20, ownShelf = false))
        assertEquals(HOME_SHELF_LIMIT - 1, foldedShelfCount(feedShelves = 20, ownShelf = true))
        assertEquals(3, foldedShelfCount(feedShelves = 3, ownShelf = true))
        assertEquals(0, foldedShelfCount(feedShelves = 0, ownShelf = false))
    }
}
