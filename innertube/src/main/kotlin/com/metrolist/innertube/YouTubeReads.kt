package com.metrolist.innertube

import com.metrolist.innertubex.InnerTubeHttpException
import com.metrolist.innertubex.InnerTubeLogLevel
import com.metrolist.innertubex.InnerTubeLogger
import com.metrolist.innertubex.models.YouTubeClient.Companion.WEB_REMIX
import com.metrolist.innertubex.models.YouTubeLocale
import com.metrolist.innertubex.pages.SyncedLyrics
import com.metrolist.innertubex.pages.syncedLyrics
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.net.Proxy
import java.util.Locale
import com.metrolist.innertubex.InnerTube as InnerTubeX

/** Who is asking, and over which network. */
data class YouTubeSession(
    val cookie: String?,
    val visitorData: String?,
    val dataSyncId: String?,
    val authUser: String,
    val gl: String,
    val hl: String,
    val useLoginForBrowse: Boolean,
    val proxy: Proxy? = null,
    val proxyAuth: String? = null,
) {
    override fun toString() = "YouTubeSession(signedIn=${cookie != null})" // never the cookie
}

/** The HTTP client innertubex sends through. The caller closes it. */
fun innertubexHttpClient(proxy: Proxy?, proxyAuth: String?) = HttpClient(OkHttp) {
    engine {
        config {
            proxy?.let { proxy(it) }
            proxyAuth?.let { auth ->
                proxyAuthenticator { _, response ->
                    // Answering the same refusal twice would loop
                    if (response.request.header("Proxy-Authorization") != null) null
                    else response.request.newBuilder().header("Proxy-Authorization", auth).build()
                }
            }
        }
    }
    install(HttpTimeout) {
        requestTimeoutMillis = 60_000
        connectTimeoutMillis = 10_000
        socketTimeoutMillis = 15_000
    }
    install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
}

/** Message only: an event's details may carry what the library treats as private. */
val innertubexLogger = InnerTubeLogger { event ->
    if (event.level == InnerTubeLogLevel.WARN || event.level == InnerTubeLogLevel.ERROR) Timber.d("innertubex ${event.tag}: ${event.message}")
}

/**
 * Everything read from YouTube, sent through innertubex and handed back as text for our own page models.
 * The library has page models too, but they leave out what the screens need (whether a playlist is the
 * listener's own, a playlist's entry ids for removal, library state), so only its requests are used.
 *
 * A failed read throws: [InnerTubeHttpException] with the status, or the network's own IOException.
 */
class YouTubeReads(
    private val http: (Proxy?, String?) -> HttpClient = ::innertubexHttpClient,
    private val session: () -> YouTubeSession,
) {
    private inner class Tubes(val proxy: Proxy?, val proxyAuth: String?) {
        val client = http(proxy, proxyAuth)
        val account = InnerTubeX(client, logger = innertubexLogger)
        /** The same account without `onBehalfOfUser`. Its own tube, because changing the id on a tube cancels what it is doing. */
        val accountUnnamed = InnerTubeX(client, logger = innertubexLogger)
        /** Same visitor, no cookie and no account id. */
        val guest = InnerTubeX(client, logger = innertubexLogger)

        fun close() {
            account.close(); accountUnnamed.close(); guest.close(); client.close()
        }
    }

    private var tubes: Tubes? = null

    /** The account id YouTube refused as `onBehalfOfUser` (see InnerTube.onBehalfOfUserRejected). */
    @Volatile private var refusedOnBehalfOf: String? = null

    @Synchronized
    private fun tubes(s: YouTubeSession): Tubes {
        val t = tubes?.takeIf { it.proxy == s.proxy && it.proxyAuth == s.proxyAuth }
            ?: Tubes(s.proxy, s.proxyAuth).also { tubes?.close(); tubes = it }
        // Nothing happens when nothing changed
        for (tube in listOf(t.account, t.accountUnnamed, t.guest)) tube.locale = YouTubeLocale(gl = s.gl, hl = s.hl)
        t.account.replaceSession(s.cookie, s.visitorData, s.dataSyncId, s.authUser, useLoginForBrowse = true)
        t.accountUnnamed.replaceSession(s.cookie, s.visitorData, null, s.authUser, useLoginForBrowse = true)
        t.guest.replaceSession(null, s.visitorData, null, "0", useLoginForBrowse = false)
        return t
    }

    /** [setLogin] sends the account along, [anonymous] keeps it out even when every browse is signed in. */
    suspend fun browse(browseId: String? = null, params: String? = null, continuation: String? = null, setLogin: Boolean = false, anonymous: Boolean = false): String =
        read(login = !anonymous && (setLogin || session().useLoginForBrowse)) { it.browse(WEB_REMIX, browseId, params, continuation) }

    /** Never with the account, as always here: what is searched for stays out of its history. */
    suspend fun search(query: String, params: String? = null): String =
        read(login = false) { it.search(WEB_REMIX, query = query, params = params, setLogin = false) }

    suspend fun suggestions(input: String): String = read(login = false) { it.getSearchSuggestions(WEB_REMIX, input) }

    suspend fun next(videoId: String?, playlistId: String?, playlistSetVideoId: String?, index: Int?, params: String?, continuation: String?): String =
        read(login = true) { it.next(WEB_REMIX, videoId, playlistId, playlistSetVideoId, index, params, continuation) }

    suspend fun queue(videoIds: List<String>?, playlistId: String?): String = read(login = false) { it.getQueue(WEB_REMIX, videoIds, playlistId) }

    /** Only YouTube's iOS app is given timed lyrics, so this one asks as that. Null when there are only plain ones. */
    suspend fun timedLyrics(browseId: String): SyncedLyrics? = tubes(session()).guest.syncedLyrics(browseId)

    suspend fun accountMenu(): String = read(login = true) { it.accountMenu(WEB_REMIX) }

    /**
     * The player answer that carries a song's play tracking URL, asked for as the listener. Without the
     * current player script's [signatureTimestamp] YouTube leaves the URL out.
     */
    suspend fun player(videoId: String, signatureTimestamp: Int?): String =
        read(login = true) { it.player(WEB_REMIX, videoId, signatureTimestamp = signatureTimestamp) }

    /** A new visitor ID, asked for without the account. */
    suspend fun newVisitorData(): String = checkNotNull(tubes(session()).guest.fetchFreshVisitorData()) { "YouTube gave no visitor ID" }

    /** Reports one play. Sent once and never repeated, so nothing here retries it. */
    suspend fun registerPlayback(url: String, cpn: String) {
        val answer = tubes(session()).account.registerPlayback(WEB_REMIX, url = url, cpn = cpn)
        if (!answer.status.isSuccess()) throw InnerTubeHttpException("registerPlayback", answer.status)
    }

    private suspend fun read(login: Boolean, call: suspend (InnerTubeX) -> HttpResponse): String {
        var sessionChanges = 0
        while (true) {
            try {
                val s = session()
                val t = tubes(s)
                if (!login || s.cookie == null) return answer(t.guest, call)
                val account = s.dataSyncId
                if (account == null || account == refusedOnBehalfOf) return answer(t.accountUnnamed, call)
                return try {
                    answer(t.account, call)
                } catch (e: InnerTubeHttpException) {
                    if (e.status.value != 400) throw e
                    // Only when the same read succeeds without the id is the id known to be the reason
                    val text = try { answer(t.accountUnnamed, call) } catch (_: InnerTubeHttpException) { throw e }
                    refusedOnBehalfOf = account
                    text
                }
            } catch (e: CancellationException) {
                // The library also cancels a signed-in request when its cookies are refreshed or the account
                // changes under it. That is not the caller being cancelled: ask again as whoever it is now.
                currentCoroutineContext().ensureActive()
                if (++sessionChanges > 2) throw IllegalStateException("The YouTube session kept changing", e)
            }
        }
    }

    private suspend fun answer(tube: InnerTubeX, call: suspend (InnerTubeX) -> HttpResponse): String {
        val response = call(tube)
        // Most calls throw by themselves, a few hand a refusal back as an answer
        if (!response.status.isSuccess()) throw InnerTubeHttpException("request", response.status)
        return response.bodyAsText()
    }

    companion object {
        @OptIn(ExperimentalSerializationApi::class)
        val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }

        /** An instrumental stretch ("\u266A") becomes an empty line, as LRC writes one. */
        fun lrc(lyrics: SyncedLyrics): String = lyrics.lines.joinToString("\n") { line ->
            val t = line.startMillis
            "[%02d:%02d.%02d]".format(Locale.ROOT, t / 60_000, t / 1000 % 60, t % 1000 / 10) + line.text.trim().takeUnless { it == "\u266A" }.orEmpty()
        }
    }
}

/** A YouTube answer as one of our models, off the caller's thread: a home page is hundreds of kilobytes. */
internal suspend inline fun <reified T> String.answerAs(): T = withContext(Dispatchers.Default) { YouTubeReads.json.decodeFromString<T>(this@answerAs) }
