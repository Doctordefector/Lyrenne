package com.lyrenne.android.download

import com.lyrenne.android.playback.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadRulesTest {
    private fun t(id: String) = Track(id, "Song $id", "Artist", null, 180_000)

    @Test
    fun queueSkipsDownloadedQueuedAndRepeats() {
        val add = DownloadRules.toQueue(listOf(t("a"), t("b"), t("c"), t("b"), t("d")), done = setOf("a"), active = setOf("c"))
        assertEquals(listOf("b", "d"), add.map { it.id })
    }

    @Test
    fun aPartialOnlyMatchesTheStreamItCameFrom() {
        assertEquals("abc-1000.part", DownloadRules.partialName("abc", 1000))
        // A re-resolve handing back another encoding has another length, so another file
        assertNotEquals(DownloadRules.partialName("abc", 1000), DownloadRules.partialName("abc", 1001))
    }

    @Test
    fun extensionFollowsTheFormat() {
        assertEquals("webm", DownloadRules.extension("audio/webm; codecs=\"opus\""))
        assertEquals("m4a", DownloadRules.extension("audio/mp4; codecs=\"mp4a.40.2\""))
        assertEquals("m4a", DownloadRules.extension(null))
    }

    @Test
    fun chunksCoverTheWholeStreamWithoutOverlap() {
        val total = DownloadRules.CHUNK * 2 + 123
        var offset = 0L
        val chunks = mutableListOf<LongRange>()
        while (offset < total) {
            val c = DownloadRules.nextChunk(offset, total)
            chunks += c
            offset = c.last + 1
        }
        assertEquals(3, chunks.size)
        assertEquals(0L, chunks.first().first)
        assertEquals(total - 1, chunks.last().last)
        chunks.zipWithNext().forEach { (a, b) -> assertEquals(a.last + 1, b.first) }
    }

    @Test
    fun resumingStartsAtTheBytesAlreadyThere() {
        assertEquals(5000L..5999L, DownloadRules.nextChunk(5000, 6000))
    }

    @Test
    fun rangedUrlUsesTheRangeParameter() {
        assertEquals("https://x/v?id=1&range=0-99", DownloadRules.rangedUrl("https://x/v?id=1", 0, 99))
        assertEquals("https://x/v?range=5-9", DownloadRules.rangedUrl("https://x/v", 5, 9))
    }

    @Test
    fun collectionStateForTheDownloadButton() {
        val ids = listOf("a", "b", "c", "d")
        assertEquals(CollectionDownload.None, DownloadRules.collectionState(ids, emptySet(), emptySet()))
        assertEquals(CollectionDownload.All, DownloadRules.collectionState(ids, ids.toSet(), emptySet()))
        val working = DownloadRules.collectionState(ids, setOf("a"), setOf("b", "c", "d"))
        assertTrue(working is CollectionDownload.Working)
        assertEquals(0.25f, (working as CollectionDownload.Working).doneShare, 0.001f)
        // Some on the phone but nothing on its way: offer to download the rest
        assertEquals(CollectionDownload.None, DownloadRules.collectionState(ids, setOf("a"), emptySet()))
        assertEquals(CollectionDownload.None, DownloadRules.collectionState(emptyList(), emptySet(), emptySet()))
        // Playlist A's download queued two songs B shares: B still offers its own Download
        assertEquals(CollectionDownload.None, DownloadRules.collectionState(ids, emptySet(), setOf("b", "c", "x")))
        // Another playlist's failures do not turn this one's button into Retry either
        assertEquals(CollectionDownload.None, DownloadRules.collectionState(ids, emptySet(), emptySet(), setOf("b")))
        assertEquals(CollectionDownload.Failed(2), DownloadRules.collectionState(ids, setOf("a", "b"), emptySet(), setOf("c", "d")))
    }

    @Test
    fun theStoreRoundTripsAndToleratesNewFields() {
        val file = DownloadsFile(
            done = listOf(DownloadedSong(SavedTrack.of(t("a")), "/x/a.m4a", 1234, 99)),
            queue = listOf(SavedTrack.of(t("b"))),
        )
        val text = DownloadRules.json.encodeToString(DownloadsFile.serializer(), file)
        assertEquals(file, DownloadRules.json.decodeFromString(DownloadsFile.serializer(), text))
        val future = text.replaceFirst("{", "{\"someday\":1,")
        assertEquals(file, DownloadRules.json.decodeFromString(DownloadsFile.serializer(), future))
    }

    @Test
    fun sizesReadNaturally() {
        assertEquals("12 KB", DownloadRules.size(12 * 1024))
        assertEquals("340 MB", DownloadRules.size(340L shl 20))
        assertEquals("1.5 GB", DownloadRules.size(3L shl 29))
    }
}
