package com.lyrenne.android.playback

import com.metrolist.innertube.NewPipeUtils
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.YouTubeClient
import com.metrolist.innertube.strategy.ContentAwareFallbackStrategy
import com.metrolist.innertube.strategy.ContentHints
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.net.HttpURLConnection
import java.net.URL

/**
 * A playable URL and the headers (the User-Agent above all) of the client that issued it, which the
 * CDN expects back.
 * [mimeType] and [contentLength] come from the format, for downloads (file type, resume point).
 */
data class ResolvedStream(
    val url: String,
    val headers: Map<String, String>,
    val mimeType: String? = null,
    val contentLength: Long? = null,
    /** The client (innertubex: its profile) that issued [url], so a URL the player is refused can skip it. */
    val client: String = "",
)

/**
 * videoId to a playable audio URL. The same approach as the desktop's getStreamUrl: ask innertubex
 * ([StreamExtraction]), and only when it has nothing walk the old innertube client chain, skip clients that need a PoToken or a login we lack, deobfuscate the
 * format URL, and check it before trusting it (an OK player response can still carry a URL
 * YouTube refuses).
 *
 * The check asks for the stream from byte 0 to the end, the way ExoPlayer opens it. A one-byte
 * request is not enough: since 2026-12 some clients' URLs answer the first 512 KB and 403 anything
 * longer, so the one-byte check passed and playback was refused on every song.
 */
object StreamResolver {
    private val strategy = ContentAwareFallbackStrategy()
    private const val TARGET_BITRATE = 256_000

    /** [skip]: client names not to ask, because the player was just refused the URL one of them gave. */
    suspend fun resolve(videoId: String, skip: Set<String> = emptySet()): ResolvedStream? = withContext(Dispatchers.IO) {
        // Without the visitor ID most clients answer with a bot check
        com.lyrenne.android.auth.Session.ensure()
        StreamExtraction.find(videoId, skip)?.let { return@withContext it }
        var unchecked: ResolvedStream? = null
        for (client in strategy.resolveClients(ContentHints()) + YouTubeClient.WEB_CREATOR) {
            if (client.clientName in skip) continue
            if (client.requirePoToken) continue
            if (client.loginRequired && YouTube.cookie == null) continue
            try {
                val sts = if (client.useSignatureTimestamp) {
                    NewPipeUtils.getSignatureTimestamp(videoId).getOrNull()
                } else null
                val response = YouTube.player(videoId, client = client, signatureTimestamp = sts).getOrNull()
                if (response?.playabilityStatus?.status != "OK") {
                    Timber.i("Stream $videoId: ${client.clientName} says ${response?.playabilityStatus?.status} ${response?.playabilityStatus?.reason.orEmpty()}")
                    continue
                }
                val audio = response.streamingData?.adaptiveFormats?.filter { it.isAudio }.orEmpty()
                val format = audio.minByOrNull { kotlin.math.abs(it.bitrate - TARGET_BITRATE) } ?: continue
                val url = NewPipeUtils.getStreamUrl(format, videoId).getOrNull() ?: continue
                val stream = ResolvedStream(url, mapOf("User-Agent" to client.userAgent), format.mimeType, format.contentLength, client.clientName)
                val code = status(stream)
                if (code in 200..299) {
                    Timber.i("Stream $videoId via ${client.clientName}")
                    return@withContext stream
                }
                Timber.i("Stream $videoId: ${client.clientName} stream refused, HTTP ${code ?: "unreachable"}")
                if (unchecked == null) unchecked = stream
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w("Stream $videoId: ${client.clientName} failed: ${e.message}")
            }
        }
        unchecked
    }

    internal fun status(stream: ResolvedStream): Int? = try {
        (URL(stream.url).openConnection() as HttpURLConnection).run {
            // Open-ended like the player's request; only the status line is read
            stream.headers.forEach(::setRequestProperty)
            setRequestProperty("Range", "bytes=0-")
            connectTimeout = 5000
            readTimeout = 5000
            responseCode.also { disconnect() }
        }
    } catch (e: Exception) {
        null
    }
}
