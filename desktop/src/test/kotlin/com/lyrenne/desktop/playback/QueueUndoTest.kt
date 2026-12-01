package com.lyrenne.desktop.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The queue panel's Undo after Remove and Clear (`undoQueueChange`). */
class QueueUndoTest {

    private fun song(n: Int, fromAutoplay: Boolean = false) =
        SongInfo(id = "id$n", title = "Song $n", artist = "Artist", thumbnailUrl = null, fromAutoplay = fromAutoplay)

    @Suppress("UNCHECKED_CAST")
    private fun DesktopPlayer.list(name: String): MutableList<SongInfo> =
        DesktopPlayer::class.java.getDeclaredField(name).apply { isAccessible = true }.get(this) as MutableList<SongInfo>

    private fun DesktopPlayer.setQueue(songs: List<SongInfo>, current: Int) {
        list("queue").apply { clear(); addAll(songs) }
        list("originalQueue").apply { clear(); addAll(songs) }
        DesktopPlayer::class.java.getDeclaredField("currentIndex").apply { isAccessible = true }.setInt(this, current)
    }

    private fun DesktopPlayer.ids() = list("queue").map { it.id }

    @Test
    fun `undo puts a removed song back where it was`() {
        val player = DesktopPlayer()
        player.setQueue((1..5).map { song(it) }, current = 2)
        val before = player.queueSnapshot()
        player.removeFromQueue(0)
        val after = player.queueSnapshot()

        assertTrue(player.undoQueueChange(before, after))
        assertEquals(listOf("id1", "id2", "id3", "id4", "id5"), player.ids())
        assertEquals(2, player.state.value.currentIndex)
        assertEquals(player.ids(), player.list("originalQueue").map { it.id })
    }

    @Test
    fun `undo brings a cleared queue back and keeps what autoplay added since`() {
        val player = DesktopPlayer()
        player.setQueue((1..4).map { song(it) }, current = 1)
        val before = player.queueSnapshot()
        player.clearQueue()
        val after = player.queueSnapshot()
        assertEquals(listOf("id2"), player.ids())
        player.list("queue").add(song(9, fromAutoplay = true))

        assertTrue(player.undoQueueChange(before, after))
        assertEquals(listOf("id1", "id2", "id3", "id4", "id9"), player.ids())
        assertEquals(1, player.state.value.currentIndex)
    }

    @Test
    fun `no undo once the queue moved on another way`() {
        val player = DesktopPlayer()
        player.setQueue((1..5).map { song(it) }, current = 2)
        val before = player.queueSnapshot()
        player.removeFromQueue(4)
        val after = player.queueSnapshot()
        player.removeFromQueue(3)

        assertFalse(player.undoQueueChange(before, after))
        assertEquals(listOf("id1", "id2", "id3"), player.ids())
    }
}
