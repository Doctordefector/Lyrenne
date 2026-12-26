package com.lyrenne.android.playback

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamUrlsTest {
    private var now = 0L
    private var account: String? = "a"
    private val asked = mutableListOf<Set<String>>()
    private var gate: CompletableDeferred<Unit>? = null
    private val clients = listOf("one", "two")

    /** Hands out the first client not skipped, or the last one again when all are; good for six hours. */
    private val urls = StreamUrls(CoroutineScope(Dispatchers.Unconfined), { now }, { account }) { id, skip ->
        asked += skip
        gate?.await()
        val client = clients.firstOrNull { it !in skip } ?: clients.last()
        ResolvedStream("https://x/$id?expire=${(now + 6 * HOUR) / 1000}", emptyMap(), client = client)
    }

    private fun play(id: String = "s") = runBlocking { urls.forPlayer(id).await()!! }

    @Test fun `one looked up ahead is played without asking again`() {
        urls.lookup("s"); play(); play()
        assertEquals(1, asked.size)
    }

    @Test fun `two asking at once share a lookup`() {
        gate = CompletableDeferred()
        assertSame(urls.lookup("s"), urls.forPlayer("s"))
        gate!!.complete(Unit)
        assertEquals(1, asked.size)
    }

    @Test fun `near its expiry, or for another account, it is looked up again`() {
        play(); now += 5 * HOUR; play(); assertEquals(1, asked.size)
        now += HOUR * 3 / 4; play(); assertEquals(2, asked.size)
        account = "b"; play(); assertEquals(3, asked.size)
    }

    @Test fun `a kept one that went stale is replaced without blaming its client`() {
        urls.lookup("s"); play()
        assertTrue(urls.refused("s"))
        assertEquals("one", play().client)
        assertEquals(emptySet<String>(), asked.last())
    }

    @Test fun `one that keeps failing after opening does not loop`() {
        var tries = 0
        do { play(); play(); tries++ } while (urls.refused("s") && tries < 20)
        assertTrue("gave up after $tries", tries <= 4)
    }

    @Test fun `a fresh one refused moves to the next client, then gives up and starts clean`() {
        assertEquals("one", play().client)
        assertTrue(urls.refused("s")); assertEquals("two", play().client)
        assertTrue(urls.refused("s")); assertEquals("two", play().client)
        assertFalse(urls.refused("s"))
        assertEquals("one", play().client)
    }

    private companion object { const val HOUR = 3_600_000L }
}
