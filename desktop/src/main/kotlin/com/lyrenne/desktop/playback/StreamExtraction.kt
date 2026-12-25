package com.lyrenne.desktop.playback

import com.lyrenne.desktop.Platform
import com.lyrenne.desktop.download.DownloadManager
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
 * Stream URLs through innertubex, upstream's successor to the vendored `innertube` module. First
 * stage of moving over: the player and the downloader ask here first and walk the old client chain
 * only when this comes back empty.
 *
 * VLC and the downloader open plain URLs, so SABR, HLS and range-bounded streams are switched off,
 * and every URL still has to pass [DownloadManager.streamStatus] the way VLC will open it.
 */
object StreamExtraction {
    /** [profile] names the YouTube client the URL came from. Pass it back as `skip` if VLC refuses it. */
    data class Found(val url: String, val contentLength: Long, val profile: String, val bitrate: Int, val mimeType: String?, val signedIn: Boolean)

    /** Tests only: leave this path out, to exercise the old chain on its own. */
    @Volatile internal var enabled = true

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
        val editorConfig = config(editor)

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

    /** The signed-in session [com.lyrenne.desktop.sync.YouTubeEdits] writes through, set to the current account. */
    @Synchronized
    internal fun editor(): InnerTube = engine().editor.also {
        it.locale = YouTubeLocale(gl = YouTube.locale.gl, hl = YouTube.locale.hl)
        it.replaceSession(YouTube.cookie, YouTube.visitorData, YouTube.dataSyncId, YouTube.authUser, useLoginForBrowse = false)
    }

    /** The current player script's timestamp, which YouTube wants before it answers a web player request in full. */
    suspend fun signatureTimestamp(videoId: String): Int? = try {
        engine().editorConfig.fetchConfig(videoId).signatureTimestamp
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        null
    } catch (e: Exception) {
        Timber.i("No player timestamp: ${e::class.simpleName}")
        null
    }

    /** What the quality setting means here. The library picks by kind, not by a bitrate. */
    internal fun qualityFor(kbps: Int, linux: Boolean = Platform.isLinux): AudioQuality = when {
        // Fedora's stock VLC may have no AAC decoder, and this one prefers Opus
        linux -> AudioQuality.AUTO
        kbps <= 128 -> AudioQuality.MP4 // AAC at about 128
        else -> AudioQuality.HIGH
    }

    /**
     * A URL that answers for [videoId], or null. Signed in first, then once more signed out, since
     * YouTube can refuse one session its streams while the same network plays without it; the other
     * way round while [sessions] says so. Runs off the caller's thread: solving the player script is
     * real work, and a click asks from the UI thread.
     */
    suspend fun find(videoId: String, quality: AudioQuality, skip: Set<String> = emptySet(), signedOutOnly: Boolean = false): Found? {
        if (!enabled) return null
        val account = YouTube.cookie != null && !signedOutOnly
        return try {
            withContext(Dispatchers.Default) {
                withTimeout(TIMEOUT_MS) {
                    val id = YouTube.dataSyncId
                    when {
                        !account -> attempt(videoId, quality, skip, signedOut = true)
                        sessions.signedOutFirst(id) ->
                            attempt(videoId, quality, skip, signedOut = true) ?: attempt(videoId, quality, skip, signedOut = false)
                        else -> attempt(videoId, quality, skip, signedOut = false)?.also { sessions.askedAccountFirst(id, videoId, worked = true) }
                            ?: attempt(videoId, quality, skip, signedOut = true)?.also { sessions.askedAccountFirst(id, videoId, worked = false) }
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            Timber.i("Stream $videoId: innertubex took too long")
            null
        }
    }

    private suspend fun attempt(videoId: String, quality: AudioQuality, skip: Set<String>, signedOut: Boolean): Found? {
        val tag = if (signedOut) " (signed out)" else ""
        val hints = ContentHints(wantVideo = false).withStreamCapabilities(allowHls = false, allowSabr = false, allowBoundedRange = false)
        val excluded = skip.toMutableSet()
        repeat(TRIES) {
            try {
                val stream = engine().extractors.getValue(signedOut).extract(videoId, hints, excluded.toSet(), quality)
                if (stream == null || stream.sabrBootstrap != null || stream.requireBoundedRange || stream.audioUrl.isBlank()) {
                    Timber.i("Stream $videoId: innertubex$tag gave no plain URL")
                    return null
                }
                val code = withContext(Dispatchers.IO) { DownloadManager.streamStatus(stream.audioUrl) }
                if (code in 200..299) {
                    Timber.i("Stream $videoId via innertubex ${stream.profileId}$tag: itag=${stream.itag} ${stream.mimeType} ${stream.bitrate?.div(1000)} kbps")
                    return Found(stream.audioUrl, stream.contentLengthBytes ?: 0L, stream.profileId, stream.bitrate ?: 0, stream.mimeType, signedIn = !signedOut)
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
