package com.lyrenne.android.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class QueueMappingTest {
    private val known = Track("a", "Risk It All", "Bruno Mars", "https://art/a", 230_000)

    @Test
    fun queuedTracksKeepWhatLyrenneKnows() {
        val queue = queueTracks(listOf(QueueEntry("a", "Risk It All (Official)", "Bruno Mars, &", null)), mapOf("a" to known))
        assertEquals(listOf(known), queue)
    }

    @Test
    fun unknownItemsFallBackToTheirMetadata() {
        val queue = queueTracks(listOf(QueueEntry("b", "Song B", "Artist B", "https://art/b")), mapOf("a" to known))
        assertEquals(listOf(Track("b", "Song B", "Artist B", "https://art/b", 0)), queue)
        val bare = queueTracks(listOf(QueueEntry("c", null, null, null)), emptyMap())
        assertEquals(Track("c", "", "", null, 0), bare.single())
    }

    @Test
    fun orderAndDuplicatesArePreserved() {
        val entries = listOf("a", "b", "a").map { QueueEntry(it, it, null, null) }
        assertEquals(listOf("a", "b", "a"), queueTracks(entries, mapOf("a" to known)).map { it.id })
    }

    @Test
    fun indexOutsideTheQueueIsMinusOne() {
        assertEquals(1, queueIndexOf(1, 3))
        assertEquals(-1, queueIndexOf(3, 3))
        assertEquals(-1, queueIndexOf(0, 0))
        assertEquals(-1, queueIndexOf(-1, 3))
    }
}
