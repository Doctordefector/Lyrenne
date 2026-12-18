package com.lyrenne.desktop.playback

import com.lyrenne.desktop.ui.components.SongSelection
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ctrl+click picks queued all at once (`SongSelection`), in the order they were picked. */
class SongSelectionTest {

    private fun song(n: Int) = SongInfo(id = "id$n", title = "Song $n", artist = "Artist", thumbnailUrl = null)

    @Suppress("UNCHECKED_CAST")
    private fun DesktopPlayer.list(name: String): MutableList<SongInfo> =
        DesktopPlayer::class.java.getDeclaredField(name).apply { isAccessible = true }.get(this) as MutableList<SongInfo>

    private fun DesktopPlayer.setQueue(songs: List<SongInfo>, current: Int) {
        list("queue").apply { clear(); addAll(songs) }
        list("originalQueue").apply { clear(); addAll(songs) }
        DesktopPlayer::class.java.getDeclaredField("currentIndex").apply { isAccessible = true }.setInt(this, current)
    }

    private fun DesktopPlayer.ids() = list("queue").map { it.id }

    @After
    fun clear() = SongSelection.clear()

    @Test
    fun `a second ctrl-click on a song unpicks it`() {
        SongSelection.toggle(song(7)); SongSelection.toggle(song(8)); SongSelection.toggle(song(7))
        assertEquals(listOf("id8"), SongSelection.songs.map { it.id })
    }

    @Test
    fun `add to queue appends in pick order and drops the pick`() {
        val player = DesktopPlayer()
        player.setQueue((1..3).map { song(it) }, current = 0)
        listOf(9, 7, 8).forEach { SongSelection.toggle(song(it)) }
        SongSelection.addToQueue(player)
        assertEquals(listOf("id1", "id2", "id3", "id9", "id7", "id8"), player.ids())
        assertTrue(SongSelection.songs.isEmpty())
    }

    @Test
    fun `play next puts the picks right after the playing song, still in pick order`() {
        val player = DesktopPlayer()
        player.setQueue((1..3).map { song(it) }, current = 0)
        listOf(9, 7, 8).forEach { SongSelection.toggle(song(it)) }
        SongSelection.playNext(player)
        assertEquals(listOf("id1", "id9", "id7", "id8", "id2", "id3"), player.ids())
    }
}
