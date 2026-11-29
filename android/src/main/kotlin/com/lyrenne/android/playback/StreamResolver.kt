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
 * A playable URL and the User-Agent of the client that issued it, which the CDN expects back.
 * [mimeType] and [contentLength] come from the format, for downloads (file type, resume point).
 */
data class ResolvedStream(val url: String, val userAgent: String, val mimeType: String? = null, val contentLength: Long? = null)

/**
 * videoId to a playable audio URL. The same approach as the desktop's getStreamUrl: walk
 * innertube's client chain, skip clients that need a PoToken or a login we lack, deobfuscate the
 * format URL, and check it with a one-byte request before trusting it (an OK player response can
 * still carry a URL YouTube refuses).
 */
object StreamResolver {
    private val strategy = ContentAwareFallbackStrategy()
    private const val TARGET_BITRATE = 256_000

    suspend fun resolve(videoId: String): ResolvedStream? = withContext(Dispatchers.IO) {
        var unchecked: ResolvedStream? = null
        for (client in strategy.resolveClients(ContentHints()) + YouTubeClient.WEB_CREATOR) {
            if (client.requirePoToken) continue
            if (client.loginRequired && YouTube.cookie == null) continue
            try {
                val sts = if (client.useSignatureTimestamp) {
                    NewPipeUtils.getSignatureTimestamp(videoId).getOrNull()
                } else null
                val response = YouTube.player(videoId, client = client, signatureTimestamp = sts).getOrNull()
                if (response?.playabilityStatus?.status != "OK") {
                    Timber.i("Stream $videoId: ${client.clientName} says ${response?.playabilityStatus?.status}")
                    continue
                }
                val audio = response.streamingData?.adaptiveFormats?.filter { it.isAudio }.orEmpty()
                val format = audio.minByOrNull { kotlin.math.abs(it.bitrate - TARGET_BITRATE) } ?: continue
                val url = NewPipeUtils.getStreamUrl(format, videoId).getOrNull() ?: continue
                val stream = ResolvedStream(url, client.userAgent, format.mimeType, format.contentLength)
                if (status(stream) in 200..299) {
                    Timber.i("Stream $videoId via ${client.clientName}")
                    return@withContext stream
                }
                Timber.i("Stream $videoId: ${client.clientName} stream refused")
                if (unchecked == null) unchecked = stream
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w("Stream $videoId: ${client.clientName} failed: ${e.message}")
            }
        }
        unchecked
    }

    private fun status(stream: ResolvedStream): Int? = try {
        (URL(stream.url).openConnection() as HttpURLConnection).run {
            setRequestProperty("Range", "bytes=0-0")
            setRequestProperty("User-Agent", stream.userAgent)
            connectTimeout = 5000
            readTimeout = 5000
            responseCode.also { disconnect() }
        }
    } catch (e: Exception) {
        null
    }
}
