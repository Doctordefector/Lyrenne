package com.lyrenne.desktop.playback

import com.lyrenne.desktop.Platform
import com.lyrenne.desktop.download.DownloadManager
import com.metrolist.innertube.YouTube
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.InnerTubeLogLevel
import com.metrolist.innertubex.InnerTubeLogger
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.StreamResolveException
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.models.YouTubeLocale
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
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

    private const val TIMEOUT_MS = 20_000L
    private const val TRIES = 3

    private class Engine(proxy: Proxy?, proxyAuth: String?) {
        val http = HttpClient(OkHttp) {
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

        // One player script cache for both, but a session each: the signed-out one never sees a cookie
        val cipher = YouTubeCipherService(http, logger = logger)
        val signedIn = InnerTube(http, logger = logger)
        val signedOut = InnerTube(http, logger = logger)
        /** Edits only. Apart from [signedIn], because edits may drop the account id YouTube refuses. */
        val editor = InnerTube(http, logger = logger)
        val extractors = mapOf(false to extractor(signedIn), true to extractor(signedOut))

        private fun extractor(tube: InnerTube) =
            InnerTubeExtractor(YtConfigParserImpl(http, tube, logger = logger, cipherService = cipher), cipher, tube, logger = logger)

        fun close() {
            signedIn.close(); signedOut.close(); editor.close(); http.close()
        }
    }

    /** Message only: an event's details may carry what the library treats as private. */
    private val logger = InnerTubeLogger { event ->
        if (event.level == InnerTubeLogLevel.WARN || event.level == InnerTubeLogLevel.ERROR) Timber.d("innertubex ${event.tag}: ${event.message}")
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

    /** What the quality setting means here. The library picks by kind, not by a bitrate. */
    internal fun qualityFor(kbps: Int, linux: Boolean = Platform.isLinux): AudioQuality = when {
        // Fedora's stock VLC may have no AAC decoder, and this one prefers Opus
        linux -> AudioQuality.AUTO
        kbps <= 128 -> AudioQuality.MP4 // AAC at about 128
        else -> AudioQuality.HIGH
    }

    /**
     * A URL that answers for [videoId], or null. Signed in first, then once more signed out, since
     * YouTube can refuse one session its streams while the same network plays without it.
     */
    suspend fun find(videoId: String, quality: AudioQuality, skip: Set<String> = emptySet(), signedOutOnly: Boolean = false): Found? {
        if (!enabled) return null
        val account = YouTube.cookie != null && !signedOutOnly
        return try {
            withTimeout(TIMEOUT_MS) {
                (if (account) attempt(videoId, quality, skip, signedOut = false) else null)
                    ?: attempt(videoId, quality, skip, signedOut = true)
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
                throw e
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
