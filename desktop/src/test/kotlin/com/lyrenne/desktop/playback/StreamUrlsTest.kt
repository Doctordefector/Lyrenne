package com.lyrenne.desktop.playback

import com.lyrenne.desktop.download.DownloadManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Collections

/** Issue #37: skipping between streamed songs took four seconds, going straight back included. */
class StreamUrlsTest {
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private var clock = 1_000_000_000_000L

    private fun url(id: String, hours: Int = 6) = "https://stream.invalid/$id?expire=${clock / 1000 + hours * 3600}&x=1"

    private val urls = StreamUrls(scope, { clock }) { id -> asked += id; delay(50); url(id) }

    private val player = DesktopPlayer().apply {
        downloadedFileFor = { null }
        autoplayAllowed = { false }
        streamFor = { id -> asked += id; "https://stream.invalid/$id?expire=${System.currentTimeMillis() / 1000 + 21600}" }
    }

    @After fun tearDown() { scope.cancel(); player.release() }

    private fun song(n: Int) = SongInfo(id = "id$n", title = "Song $n", artist = "Artist", thumbnailUrl = null)

    @Test
    fun `callers asking at once share one lookup`() = runBlocking {
        val got = List(5) { async(Dispatchers.Default) { urls.lookup("a").await() } }.awaitAll()
        assertEquals(1, got.toSet().size)
        assertEquals(listOf("a"), asked)
    }

    @Test
    fun `a URL is kept until it is about to expire`() = runBlocking {
        urls.lookup("a").await()
        assertTrue(urls.isReady("a"))
        urls.lookup("a").await()
        assertEquals(1, asked.size)
        clock += 5 * 3600_000L + 31 * 60_000L // under half an hour left
        assertFalse(urls.isReady("a"))
        urls.lookup("a").await()
        assertEquals(2, asked.size)
    }

    @Test
    fun `failures, URLs without an expiry and refused URLs are asked for again`() = runBlocking {
        val answers = ArrayDeque(listOf({ null }, { error("offline") }, { "https://stream.invalid/a" }, { url("a") }, { url("a") }))
        val u = StreamUrls(scope, { clock }) { answers.removeFirst()() }
        assertNull(u.lookup("a").await())
        assertTrue(runCatching { u.lookup("a").await() }.isFailure)
        assertEquals("https://stream.invalid/a", u.lookup("a").await())
        assertFalse(u.isReady("a"))
        u.lookup("a").await()
        assertTrue(u.isReady("a"))
        u.forget("a")
        assertFalse(u.isReady("a"))
        u.lookup("a").await()
        assertTrue(answers.isEmpty())
    }

    @Test
    fun `a caller that gives up does not end the lookup for the rest`() = runBlocking {
        val caller = launch(Dispatchers.Default) { urls.lookup("a").await() }
        while (asked.isEmpty()) delay(1)
        caller.cancelAndJoin()
        assertEquals(url("a"), urls.lookup("a").await())
        assertEquals(1, asked.size)
    }

    @Test
    fun `next is found ahead and previous is remembered`() = runBlocking {
        player.playQueue((1..3).map(::song))
        withTimeout(5_000) { while ("id2" !in asked) delay(20) }
        assertEquals("only the next song is looked up", listOf("id1", "id2"), asked.toList())
        player.playNext()
        player.playPrevious()
        assertEquals("id1", player.state.value.currentSong?.id)
        assertEquals(listOf("id1", "id2"), asked.toList())
    }

    @Test
    fun `a failed look ahead says nothing about the song that is playing`() = runBlocking {
        val streams = player.streamFor
        player.streamFor = { id -> if (id == "id2") { asked += id; error("offline") } else streams(id) }
        player.playQueue((1..3).map(::song))
        withTimeout(5_000) { while ("id2" !in asked) delay(20) }
        delay(50)
        assertNull(player.state.value.error)
        player.playNext()
        assertTrue(player.state.value.error!!.contains("offline"))
        assertFalse(player.loading.value)
    }

    @Test
    fun `loading shows while a stream is on its way and lookups leave the caller's thread`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val threads = Collections.synchronizedSet(mutableSetOf<Thread>())
        val here = Thread.currentThread()
        player.streamFor = { id -> threads += Thread.currentThread(); gate.await(); "https://stream.invalid/$id" }
        val start = launch { player.playSong(song(1)) }
        withTimeout(5_000) { player.loading.first { it } }
        gate.complete(Unit)
        start.join()
        assertFalse(player.loading.value)
        assertFalse(here in threads)
    }

    @Test
    fun `an account refused twice in a row goes second for a while`() {
        val order = SessionOrder { clock }
        order.askedAccountFirst("me", "a", worked = false)
        order.askedAccountFirst("me", "a", worked = false)
        assertFalse("one song says nothing about the account", order.signedOutFirst("me"))
        order.askedAccountFirst("me", "b", worked = true)
        order.askedAccountFirst("me", "c", worked = false)
        assertFalse(order.signedOutFirst("me"))
        order.askedAccountFirst("me", "d", worked = false)
        assertTrue(order.signedOutFirst("me"))
        assertFalse("another account starts afresh", order.signedOutFirst("you"))
        clock += 11 * 60_000L
        assertFalse("the account gets another chance", order.signedOutFirst("me"))
        order.askedAccountFirst("me", "e", worked = false)
        assertTrue("and one more refusal is enough", order.signedOutFirst("me"))
    }

    @Test
    fun `lines VLC logs on every start are not a cause`() {
        assertTrue(isVlcNoise("avcodec", "Unknown option \"threads\""))
        assertTrue(isVlcNoise("main", "option sub-delay does not exist"))
        assertFalse(isVlcNoise("http", "local stream 1 error: Cancellation (0x8)"))
        assertFalse(isVlcNoise("main", "Your input can't be opened"))
    }

    @Test
    fun `a download's file name gives the artist the library does not have`() {
        fun artist(file: String, title: String) = DownloadManager.artistFromFile(File("Downloads", file), title)
        assertEquals("Queen", artist("Queen - Bohemian Rhapsody.m4a", "Bohemian Rhapsody"))
        assertEquals("Queen", artist("Queen - Bohemian Rhapsody (2).m4a", "Bohemian Rhapsody"))
        assertEquals("A - B", artist("A - B - What_.m4a", "What?"))
        assertEquals("Peter", artist("Peter - Song (2).m4a", "Song (2)"))
        assertNull(artist("Bohemian Rhapsody.m4a", "Bohemian Rhapsody"))
        assertNull(artist("Unknown Artist - Song.m4a", "Song"))
        assertNull(artist("dQw4w9WgXcQ.m4a", "Song"))
    }
}
