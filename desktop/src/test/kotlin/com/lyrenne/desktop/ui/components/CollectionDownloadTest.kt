package com.lyrenne.desktop.ui.components

import com.lyrenne.desktop.download.DownloadProgress
import com.lyrenne.desktop.download.DownloadStatus
import org.junit.Assert.assertEquals
import org.junit.Test

/** What an album's or playlist's download button shows (`collectionDownloadState`). */
class CollectionDownloadTest {
    private val ids = listOf("a", "b", "c", "d")
    private fun p(id: String, status: DownloadStatus) = DownloadProgress(id, id, 0, status)

    @Test
    fun `nothing on disk is a download button`() {
        assertEquals(CollectionDownload.None, collectionDownloadState(ids, emptySet(), emptyMap()))
        assertEquals(CollectionDownload.None, collectionDownloadState(emptyList(), emptySet(), emptyMap()))
    }

    @Test
    fun `queued or downloading songs make it a stop button with progress`() {
        val state = collectionDownloadState(
            ids, setOf("a"), mapOf("b" to p("b", DownloadStatus.DOWNLOADING), "c" to p("c", DownloadStatus.PENDING), "d" to p("d", DownloadStatus.PENDING))
        )
        assertEquals(CollectionDownload.Working(1, 4), state)
    }

    @Test
    fun `failures show once nothing is working`() {
        val failed = mapOf("b" to p("b", DownloadStatus.ERROR), "c" to p("c", DownloadStatus.ERROR), "d" to p("d", DownloadStatus.ERROR))
        assertEquals(CollectionDownload.Failed(3), collectionDownloadState(ids, setOf("a"), failed))
        val alsoWorking = failed + ("c" to p("c", DownloadStatus.RETRYING))
        assertEquals(CollectionDownload.Working(1, 4), collectionDownloadState(ids, setOf("a"), alsoWorking))
    }

    @Test
    fun `all on disk offers removal, but not while a playlist is still loading`() {
        val all = ids.toSet()
        assertEquals(CollectionDownload.All, collectionDownloadState(ids, all, emptyMap()))
        assertEquals(CollectionDownload.None, collectionDownloadState(ids, all, emptyMap(), complete = false))
        // A song listed twice is still one song
        assertEquals(CollectionDownload.All, collectionDownloadState(ids + "a", all, emptyMap()))
    }

    @Test
    fun `songs another playlist queued leave this one a download button`() {
        val shared = mapOf("b" to p("b", DownloadStatus.DOWNLOADING), "c" to p("c", DownloadStatus.ERROR))
        assertEquals(CollectionDownload.None, collectionDownloadState(ids, emptySet(), shared))
    }
}
