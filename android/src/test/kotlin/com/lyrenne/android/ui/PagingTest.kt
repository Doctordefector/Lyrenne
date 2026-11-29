package com.lyrenne.android.ui

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PagingTest {
    /** A list of [total] songs served 100 per page, like Liked Music. */
    private fun pages(total: Int): Map<String?, ListPage<Int>> {
        val chunks = (0 until total).chunked(100)
        return chunks.indices.associate { i ->
            (if (i == 0) null else "t$i") to ListPage(chunks[i], if (i + 1 < chunks.size) "t${i + 1}" else null)
        }
    }

    @Test
    fun followsTheListPastTheFirstHundredToItsEnd() = runBlocking {
        val p = pages(742)
        val progress = mutableListOf<Pair<Int, Boolean>>()
        val r = Paging.all(p.getValue(null), maxPages = 200, fetch = { p[it] }) { items, more -> progress += items.size to more }
        assertEquals(742, r.items.size)
        assertEquals((0 until 742).toList(), r.items)
        assertTrue(r.complete)
        assertEquals(100 to true, progress.first())
        assertEquals(742 to false, progress.last())
    }

    @Test
    fun aFailedPageKeepsWhatArrivedAndSaysSo() = runBlocking {
        val p = pages(350)
        val r = Paging.all(p.getValue(null), maxPages = 200, fetch = { t -> if (t == "t2") null else p[t] })
        assertEquals(200, r.items.size)
        assertFalse(r.complete)
    }

    @Test
    fun aLoopingTokenOrTheCapStopsIt() = runBlocking {
        val loop = Paging.all(ListPage(listOf(1), "a"), maxPages = 200, fetch = { ListPage(listOf(2), "a") })
        assertEquals(listOf(1, 2), loop.items)
        assertFalse(loop.complete)
        var n = 0
        val capped = Paging.all(ListPage(listOf(0), "t0"), maxPages = 5, fetch = { ListPage(listOf(++n), "t$n") })
        assertEquals(5, capped.items.size)
        assertFalse(capped.complete)
    }

    @Test
    fun aSinglePageListIsComplete() = runBlocking {
        val r = Paging.all(ListPage(listOf(1, 2, 3), null), maxPages = 200, fetch = { error("never asked") })
        assertEquals(listOf(1, 2, 3), r.items)
        assertTrue(r.complete)
    }
}
