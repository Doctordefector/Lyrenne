package com.lyrenne.desktop.sync

import com.metrolist.innertubex.InnerTube
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException

/** What goes to YouTube for each edit, and what its answers are taken to mean. Offline. */
class YouTubeEditsTest {
    private val sent = mutableListOf<Pair<String, String>>()
    private val refusal = """{"error":{"code":400,"message":"Request contains an invalid argument.","status":"INVALID_ARGUMENT"}}"""

    private fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(body, status, headersOf("Content-Type", "application/json"))

    private fun edits(account: () -> String? = { "123" }, answer: suspend MockRequestHandleScope.(HttpRequestData, String) -> HttpResponseData): YouTubeEdits {
        val http = HttpClient(MockEngine { request ->
            val body = request.body.toByteArray().decodeToString()
            sent += request.url.encodedPath.substringAfter("/v1/") to body
            answer(request, body)
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        val tube = InnerTube(http)
        return YouTubeEdits {
            tube.also { it.replaceSession("SAPISID=x; SID=y", "visitor", account(), "0", useLoginForBrowse = false) }
        }
    }

    @Test fun `each edit goes to its own endpoint with its own ids`() = runBlocking {
        val e = edits { _, _ -> json("{}") }
        assertTrue(e.likeVideo("vid", true).isSuccess)
        assertTrue(e.likeVideo("vid", false).isSuccess)
        assertTrue(e.likePlaylist("PLx", false).isSuccess)
        assertTrue(e.addToPlaylist("PLx", "vid").isSuccess)
        assertTrue(e.removeFromPlaylist("PLx", videoId = "vid", setVideoId = "SET").isSuccess)
        assertTrue(e.renamePlaylist("PLx", "New name").isSuccess)
        assertTrue(e.deletePlaylist("PLx").isSuccess)
        assertEquals(
            listOf("like/like", "like/removelike", "like/removelike", "browse/edit_playlist", "browse/edit_playlist", "browse/edit_playlist", "playlist/delete"),
            sent.map { it.first }
        )
        assertTrue("\"removedVideoId\":\"vid\"" in sent[4].second && "\"setVideoId\":\"SET\"" in sent[4].second)
        assertTrue("New name" in sent[5].second)
    }

    @Test fun `a refused edit is a failure, with its status`() = runBlocking {
        val failure = edits { _, _ -> json("""{"error":{"status":"NOT_FOUND"}}""", HttpStatusCode.NotFound) }.deletePlaylist("PLx").exceptionOrNull()
        assertEquals(404, (failure as EditRefusedException).status)
        assertEquals("HTTP 404 NOT_FOUND", failure.message)
        assertEquals(1, sent.size)
    }

    @Test fun `the account id is dropped once YouTube refuses it, and stays dropped for that account only`() = runBlocking {
        var account = "123"
        val e = edits({ account }) { _, body -> if ("onBehalfOfUser\":\"123" in body) json(refusal, HttpStatusCode.BadRequest) else json("{}") }
        assertTrue(e.addToPlaylist("PLx", "a").isSuccess)
        assertEquals(2, sent.size)
        assertTrue(e.addToPlaylist("PLx", "b").isSuccess)
        assertEquals("the second edit asked with the refused id again", 3, sent.size)
        account = "brand"
        assertTrue(e.addToPlaylist("PLx", "c").isSuccess)
        assertTrue("onBehalfOfUser\":\"brand" in sent.last().second)
    }

    @Test fun `a 400 that has nothing to do with the account id is not blamed on it`() = runBlocking {
        val e = edits { _, _ -> json(refusal, HttpStatusCode.BadRequest) }
        assertTrue(e.renamePlaylist("PLx", "").isFailure)
        sent.clear()
        e.renamePlaylist("PLx", "")
        assertTrue("onBehalfOfUser\":\"123" in sent.first().second)
    }

    @Test fun `a dropped connection repeats a like but never an add`() = runBlocking {
        var left = 1
        val e = edits { _, _ -> if (left-- > 0) throw IOException("reset") else json("{}") }
        assertTrue(e.likeVideo("vid", true).isSuccess)
        assertEquals(2, sent.size)
        sent.clear(); left = 1
        assertTrue("the song may already be in", e.addToPlaylist("PLx", "vid").isFailure)
        assertEquals(1, sent.size)
    }

    @Test fun `an add that never left is tried again`() = runBlocking {
        var left = 1
        val e = edits { _, _ -> if (left-- > 0) throw ConnectException("refused") else json("{}") }
        assertTrue(e.addToPlaylist("PLx", "vid").isSuccess)
    }

    @Test fun `a new playlist gives its id, or fails`() = runBlocking {
        assertEquals("PLnew", edits { _, _ -> json("""{"playlistId":"PLnew"}""") }.createPlaylist("Mine").getOrThrow())
        assertTrue("PRIVATE" in sent.last().second)
        assertTrue(edits { _, _ -> json("{}") }.createPlaylist("Mine").isFailure)
    }

    @Test fun `a cover goes up in three steps, and an unreadable answer is still a success`() = runBlocking {
        val e = edits { request, _ ->
            when {
                request.headers["X-Goog-Upload-Command"] == "start" -> respond("", headers = headersOf("X-Guploader-Uploadid", "UP"))
                request.headers["X-Goog-Upload-Command"] == "upload, finalize" -> json("""{"encryptedBlobId":"BLOB","new":1}""")
                else -> json("""{"newHeader":"unexpected"}""")
            }
        }
        val result = e.setCover("PLx", byteArrayOf(1, 2, 3))
        assertTrue(result.toString(), result.isSuccess)
        assertNull(result.getOrThrow())
        assertEquals(3, sent.size)
        assertTrue("BLOB" in sent.last().second)
        assertFalse("onBehalfOfUser" in sent.first().second)
    }
}
