package com.lyrenne.desktop.ui

import com.lyrenne.desktop.download.DownloadStatus
import com.lyrenne.desktop.ui.components.DockSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The dock's two pinned buttons and the Library rail status. */
class DockSlotsTest {
    @Test
    fun `stored slots parse to two distinct buttons, defaults filling gaps`() {
        assertEquals(DockSlot.DEFAULT, DockSlot.parse(null))
        assertEquals(listOf(DockSlot.History, DockSlot.Stage), DockSlot.parse("History,Stage"))
        assertEquals(listOf(DockSlot.Stage, DockSlot.Lyrics), DockSlot.parse("Stage,Stage"))
        assertEquals(listOf(DockSlot.Queue, DockSlot.Lyrics), DockSlot.parse("Bogus,Queue"))
        assertEquals(DockSlot.DEFAULT, DockSlot.parse(""))
    }

    @Test
    fun `pinning a button the other slot holds swaps the two`() {
        val start = listOf(DockSlot.Lyrics, DockSlot.Queue)
        assertEquals(listOf(DockSlot.Stage, DockSlot.Queue), DockSlot.pin(start, 0, DockSlot.Stage))
        assertEquals(listOf(DockSlot.Queue, DockSlot.Lyrics), DockSlot.pin(start, 0, DockSlot.Queue))
        assertEquals(start, DockSlot.parse(DockSlot.store(start)))
    }

    @Test
    fun `library status counts what is left, then what failed`() {
        assertNull(downloadsStatus(emptyList()))
        assertNull(downloadsStatus(listOf(DownloadStatus.COMPLETED, DownloadStatus.CANCELLED)))
        assertEquals("2 left", downloadsStatus(listOf(DownloadStatus.PENDING, DownloadStatus.RETRYING, DownloadStatus.ERROR)))
        assertEquals("1 failed", downloadsStatus(listOf(DownloadStatus.ERROR, DownloadStatus.COMPLETED)))
    }
}
