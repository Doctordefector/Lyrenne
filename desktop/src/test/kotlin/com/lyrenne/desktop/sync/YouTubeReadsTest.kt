package com.lyrenne.desktop.sync

import com.lyrenne.desktop.lyrics.LyricsCandidate
import com.metrolist.innertube.YouTubeReads
import com.metrolist.innertube.YouTubeSession
import com.metrolist.innertube.models.response.GetSearchSuggestionsResponse
import com.metrolist.innertubex.InnerTubeHttpException
import com.metrolist.innertubex.pages.LyricLine
import com.metrolist.innertubex.pages.SyncedLyrics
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which reads carry the account, and what a refusal or a changed session means. Offline. */
class YouTubeReadsTest {
    private class Sent(val path: String, val body: String, val cookie: String, val signed: Boolean)

    private val sent = mutableListOf<Sent>()
    private var session = YouTubeSession("SAPISID=x; SID=secret", "visitor", "123", "0", "US", "en", useLoginForBrowse = false)

    private fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(body, status, headersOf("Content-Type", "application/json"))

    private fun reads(answer: suspend MockRequestHandleScope.(HttpRequestData, String) -> HttpResponseData = { _, _ -> json("{}") }) =
        YouTubeReads({ _, _ ->
            HttpClient(MockEngine { request ->
                val body = request.body.toByteArray().decodeToString()
                synchronized(sent) {
                    sent += Sent(request.url.encodedPath.substringAfter("/v1/"), body, request.headers["Cookie"].orEmpty(), request.headers["Authorization"] != null)
                }
                answer(request, body)
            }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        }) { session }

    private fun Sent.asAccount() = signed && "secret" in cookie && "onBehalfOfUser\":\"123" in body
    private fun Sent.asGuest() = !signed && "secret" !in cookie && "123" !in body

    @Test fun `only what needs the account carries it`() = runBlocking {
        val r = reads()
        r.search("private thoughts"); r.suggestions("priv"); r.queue(listOf("a"), null); r.browse("FEmusic_home")
        assertEquals(4, sent.count { it.asGuest() })
        sent.clear()
        r.browse("FEmusic_history", setLogin = true); r.next("a", null, null, null, null, null); r.accountMenu()
        assertEquals(3, sent.count { it.asAccount() })
        assertEquals(listOf("browse", "next", "account/account_menu"), sent.map { it.path })
    }

    @Test fun `a personal home is signed in, a signed-out browse of it is not`() = runBlocking {
        session = session.copy(useLoginForBrowse = true)
        val r = reads()
        r.browse("FEmusic_home"); r.browse("VLPLx", setLogin = true, anonymous = true)
        assertTrue(sent[0].asAccount())
        assertTrue(sent[1].asGuest())
    }

    @Test fun `signed out nothing carries an account`() = runBlocking {
        session = session.copy(cookie = null, dataSyncId = null)
        val r = reads()
        r.browse("FEmusic_home", setLogin = true); r.next("a", null, null, null, null, null)
        assertEquals(2, sent.count { it.asGuest() })
    }

    @Test fun `a refusal is thrown with its status`() = runBlocking {
        val e = runCatching { reads { _, _ -> json("{}", HttpStatusCode.Forbidden) }.search("x") }.exceptionOrNull()
        assertEquals(403, (e as InnerTubeHttpException).status.value)
        assertTrue("403" in e.message!!)
        // The one call the library hands back as an ordinary answer
        assertTrue(runCatching { reads { _, _ -> json("{}", HttpStatusCode.Unauthorized) }.accountMenu() }.exceptionOrNull() is InnerTubeHttpException)
    }

    @Test fun `a refused account id is dropped for that account, and a plain 400 is not blamed on it`() = runBlocking {
        val r = reads { _, body -> if ("onBehalfOfUser\":\"123" in body) json("{}", HttpStatusCode.BadRequest) else json("{}") }
        r.browse("a", setLogin = true); r.browse("b", setLogin = true)
        assertEquals("the second read tried the refused id again", 3, sent.size)
        assertTrue(sent.last().signed)
        session = session.copy(dataSyncId = "brand")
        r.browse("c", setLogin = true)
        assertTrue("onBehalfOfUser\":\"brand" in sent.last().body)

        sent.clear()
        session = session.copy(dataSyncId = "123")
        val broken = reads { _, _ -> json("{}", HttpStatusCode.BadRequest) }
        repeat(2) { assertTrue(runCatching { broken.browse("a", setLogin = true) }.isFailure) }
        assertEquals(4, sent.size)
    }

    @Test fun `refreshed cookies mid-read ask again instead of looking cancelled`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val never = CompletableDeferred<Unit>()
        val r = reads { request, _ ->
            if ("fresh" !in request.headers["Cookie"].orEmpty()) { started.complete(Unit); never.await() }
            json("""{"ok":true}""")
        }
        val first = async { r.browse("FEmusic_history", setLogin = true) }
        started.await()
        session = session.copy(cookie = "SAPISID=x; SID=secret; NEW=fresh")
        r.browse("FEmusic_home", setLogin = true) // any other read brings the new cookies in
        assertEquals("""{"ok":true}""", withTimeout(5_000) { first.await() })
    }

    @Test fun `a caller who leaves is cancelled for real`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val r = reads { _, _ -> started.complete(Unit); CompletableDeferred<Unit>().await(); json("{}") }
        var ended = false
        val job = launch { r.browse("a", setLogin = true); ended = true }
        started.await()
        withTimeout(5_000) { job.cancelAndJoin() }
        assertFalse(ended)
        assertEquals(1, sent.size)
    }

    @Test fun `timed lyrics become LRC our parser reads`() {
        val lrc = YouTubeReads.lrc(SyncedLyrics(listOf(LyricLine("♪", 0, 900), LyricLine("First line", 61_230, 64_000))))
        assertEquals("[00:00.00]\n[01:01.23]First line", lrc)
        val lines = LyricsCandidate("YouTube", lrc).lines!!
        assertEquals(61_230L, lines.first { it.text == "First line" }.timeMs)
    }

    @Test fun `suggestions are read in both layouts YouTube sends`() {
        val rows = """[{"searchSuggestionRenderer":{"suggestion":{"runs":[{"text":"daft p"},{"text":"unk"}]},"navigationEndpoint":{}}}]"""
        val old = """{"contents":[{"searchSuggestionsSectionRenderer":{"contents":$rows}},{"somethingNewRenderer":{}}]}"""
        val new = """{"contents":[{"sectionListRenderer":{"contents":[{"musicShelfRenderer":{"contents":$rows}},{"musicShelfRenderer":{}}]}}]}"""
        for (answer in listOf(old, new)) {
            val found = YouTubeReads.json.decodeFromString<GetSearchSuggestionsResponse>(answer).rows
            assertEquals(answer, listOf("daft punk"), found.map { r -> r.searchSuggestionRenderer!!.suggestion.runs!!.joinToString("") { it.text } })
        }
        assertEquals(0, YouTubeReads.json.decodeFromString<GetSearchSuggestionsResponse>("{}").rows.size)
    }
}
