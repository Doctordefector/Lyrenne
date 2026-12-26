package com.lyrenne.android.playback

import com.metrolist.innertube.YouTube
import com.metrolist.innertube.innertubexHttpClient
import com.metrolist.innertube.innertubexLogger
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.StreamResolveException
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.models.YouTubeLocale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import timber.log.Timber
import java.net.Proxy

/**
 * Stream URLs through innertubex, upstream's successor to the vendored `innertube` module, as the
 * desktop does (its `StreamExtraction`; carry fixes over). [StreamResolver] asks here first and walks
 * the old client chain only when this comes back empty.
 *
 * ExoPlayer and the downloader open plain URLs, so SABR, HLS and range-bounded streams are switched
 * off, and every URL still has to pass [StreamResolver.status] the way the player will open it.
 */
object StreamExtraction {
    /** Shared by the player and the downloader: what one learns about the account helps the other. */
    internal val sessions = SessionOrder()

    private const val TIMEOUT_MS = 20_000L
    private const val TRIES = 3

    private class Engine(proxy: Proxy?, proxyAuth: String?) {
        val http = innertubexHttpClient(proxy, proxyAuth)

        // One player script cache for both, but a session each: the signed-out one never sees a cookie
        val cipher = YouTubeCipherService(http, logger = innertubexLogger)
        val signedIn = InnerTube(http, logger = innertubexLogger)
        val signedOut = InnerTube(http, logger = innertubexLogger)
        /** Edits only. Apart from [signedIn], because edits may drop the account id YouTube refuses. */
        val editor = InnerTube(http, logger = innertubexLogger)
        val extractors = mapOf(false to extractor(signedIn, config(signedIn)), true to extractor(signedOut, config(signedOut)))

        private fun config(tube: InnerTube) = YtConfigParserImpl(http, tube, logger = innertubexLogger, cipherService = cipher)
        private fun extractor(tube: InnerTube, config: YtConfigParserImpl) = InnerTubeExtractor(config, cipher, tube, logger = innertubexLogger)

        fun close() {
            signedIn.close(); signedOut.close(); editor.close(); http.close()
        }
    }

    private var engine: Pair<Pair<Proxy?, String?>, Engine>? = null

    /** The engine for the current proxy, carrying the current account. */
    @Synchronized
    private fun engine(): Engine {
        val network = YouTube.proxy to YouTube.proxyAuth
        val current = engine?.takeIf { it.first == network }?.second ?: Engine(network.first, network.second).also {
            engine?.second?.close()
            engine = network to it
        }
        val locale = YouTube.locale.let { YouTubeLocale(gl = it.gl, hl = it.hl) }
        // Neither does anything when nothing changed; an account switch drops what the old one had cached
        current.signedIn.locale = locale
        current.signedIn.replaceSession(YouTube.cookie, YouTube.visitorData, YouTube.dataSyncId, YouTube.authUser, useLoginForBrowse = false)
        current.signedOut.locale = locale
        return current
    }

    /** The signed-in session [com.lyrenne.android.library.YouTubeEdits] writes through, set to the current account. */
    @Synchronized
    internal fun editor(): InnerTube = engine().editor.also {
        it.locale = YouTubeLocale(gl = YouTube.locale.gl, hl = YouTube.locale.hl)
        it.replaceSession(YouTube.cookie, YouTube.visitorData, YouTube.dataSyncId, YouTube.authUser, useLoginForBrowse = false)
    }

    /**
     * A URL that answers for [videoId], or null. Signed in first, then once more signed out, since
     * YouTube can refuse one session its streams while the same network plays without it; the other
     * way round while [sessions] says so. Runs off the caller's thread: solving the player script is
     * real work, and a click asks from the UI thread.
     */
    suspend fun find(videoId: String, skip: Set<String> = emptySet()): ResolvedStream? {
        val account = YouTube.cookie != null
        return try {
            withContext(Dispatchers.Default) {
                withTimeout(TIMEOUT_MS) {
                    val id = YouTube.dataSyncId
                    when {
                        !account -> attempt(videoId, skip, signedOut = true)
                        sessions.signedOutFirst(id) ->
                            attempt(videoId, skip, signedOut = true) ?: attempt(videoId, skip, signedOut = false)
                        else -> attempt(videoId, skip, signedOut = false)?.also { sessions.askedAccountFirst(id, videoId, worked = true) }
                            ?: attempt(videoId, skip, signedOut = true)?.also { sessions.askedAccountFirst(id, videoId, worked = false) }
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            Timber.i("Stream $videoId: innertubex took too long")
            null
        }
    }

    private suspend fun attempt(videoId: String, skip: Set<String>, signedOut: Boolean): ResolvedStream? {
        val tag = if (signedOut) " (signed out)" else ""
        val hints = ContentHints(wantVideo = false).withStreamCapabilities(allowHls = false, allowSabr = false, allowBoundedRange = false)
        val excluded = skip.toMutableSet()
        repeat(TRIES) {
            try {
                val stream = engine().extractors.getValue(signedOut).extract(videoId, hints, excluded.toSet(), AudioQuality.HIGH)
                if (stream == null || stream.sabrBootstrap != null || stream.requireBoundedRange || stream.audioUrl.isBlank()) {
                    Timber.i("Stream $videoId: innertubex$tag gave no plain URL")
                    return null
                }
                val found = ResolvedStream(
                    url = stream.audioUrl,
                    // The player asks for its own range
                    headers = stream.headers.filterKeys { !it.equals("Range", ignoreCase = true) },
                    mimeType = stream.mimeType,
                    contentLength = stream.contentLengthBytes?.takeIf { it > 0 },
                    client = stream.profileId,
                )
                val code = withContext(Dispatchers.IO) { StreamResolver.status(found) }
                if (code in 200..299) {
                    Timber.i("Stream $videoId via innertubex ${stream.profileId}$tag: itag=${stream.itag} ${stream.mimeType} ${stream.bitrate?.div(1000)} kbps")
                    return found
                }
                Timber.i("Stream $videoId: innertubex ${stream.profileId}$tag stream refused, HTTP ${code ?: "unreachable"}")
                if (!excluded.add(stream.profileId)) return null
            } catch (e: CancellationException) {
                // The library also cancels a lookup when the account's cookies are refreshed under it. Only
                // when this lookup itself was cancelled is that the end; else ask again as the new session.
                currentCoroutineContext().ensureActive()
                Timber.i("Stream $videoId: innertubex$tag session changed, asking again")
            } catch (e: StreamResolveException) {
                Timber.i("Stream $videoId: innertubex$tag says ${e.reason}")
                return null
            } catch (e: Exception) {
                Timber.i("Stream $videoId: innertubex$tag failed: ${e::class.simpleName}")
                return null
            }
        }
        return null
    }
}

/**
 * Which session to ask for a stream first. YouTube can refuse one account every stream while the
 * same network plays signed out. Asking the account first then cost each song a failed lookup, so
 * once two songs in a row went that way, signed out goes first for a while (issue #37). Only the
 * order changes: the account is still asked when signed out has nothing (uploads, Premium songs).
 */
internal class SessionOrder(private val now: () -> Long = System::currentTimeMillis) {
    private var account: String? = null
    private val refused = mutableSetOf<String>()
    private var until = 0L

    @Synchronized
    fun signedOutFirst(account: String?): Boolean = account == this.account && now() < until

    /** The account was asked first for [videoId]; [worked] is false when only signed out had it. */
    @Synchronized
    fun askedAccountFirst(account: String?, videoId: String, worked: Boolean) {
        if (worked || account != this.account) {
            this.account = account
            refused.clear()
            until = 0L
        }
        if (worked) return
        refused += videoId
        if (refused.size >= SONGS) until = now() + FOR_MS
    }

    private companion object {
        const val SONGS = 2
        const val FOR_MS = 10 * 60_000L
    }
}
