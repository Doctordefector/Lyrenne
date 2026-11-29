package com.lyrenne.android.library

import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryRulesTest {
    @Test
    fun aListFetchedBeforeAnUnlikeCannotUndoIt() {
        // "b" was unliked here at t=200; a Liked Music page fetched from t=100 still lists it
        val add = LikeRules.learnable(listOf("a", "b", "c"), editedAt = mapOf("b" to 200L, "c" to 50L), fetchedAt = 100L)
        assertEquals(listOf("a", "c"), add)
    }

    @Test
    fun searchHistoryKeepsTheNewestOnceAndCaps() {
        var h = listOf<String>()
        h = SearchHistory.add(h, "radiohead")
        h = SearchHistory.add(h, "bjork")
        h = SearchHistory.add(h, "Radiohead ")
        assertEquals(listOf("Radiohead", "bjork"), h)
        repeat(30) { h = SearchHistory.add(h, "q$it") }
        assertEquals(SearchHistory.MAX, h.size)
        assertEquals("q29", h.first())
        assertEquals(h, SearchHistory.decode(SearchHistory.encode(h)))
        assertEquals(h, SearchHistory.add(h, "   "))
    }
}
