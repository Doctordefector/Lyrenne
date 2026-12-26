package com.lyrenne.desktop.sync

import com.lyrenne.desktop.playback.StreamExtraction
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.models.YouTubeClient.Companion.WEB_REMIX
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import timber.log.Timber
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException

/** YouTube answered an edit with something other than success. The status is in the message for [YouTubeWrites.refusalMessage]. */
class EditRefusedException(val status: Int, reason: String?) :
    IllegalStateException("HTTP $status" + reason?.let { " $it" }.orEmpty())

/**
 * Likes and playlist edits through innertubex (stage 2 of the move, see CLAUDE.md). The same calls
 * and Result shape as the vendored `YouTube` object had, so callers only changed the name.
 *
 * innertubex hands a refused edit back as an ordinary response, so every answer is checked here:
 * unchecked, a failed edit would look like it worked.
 *
 * Covers are not here on purpose: innertubex 0.14.0 leaves `imageKey` out of the cover edit and
 * YouTube refuses it with 400 (checked live). They stay on `innertube` until that is fixed there.
 */
class YouTubeEdits internal constructor(private val tube: () -> InnerTube) {
    companion object {
        /** The signed-in account's edits. */
        val live = YouTubeEdits { StreamExtraction.editor() }

        private val json = Json { ignoreUnknownKeys = true }
        private const val TRIES = 3
    }

    /**
     * The account id YouTube refused as `onBehalfOfUser`. Since December 2026 it answers
     * `400 INVALID_ARGUMENT` to playlist edits carrying it for an ordinary account, while a brand
     * account may need it. So it is sent until refused once, then left out for that account.
     */
    @Volatile private var refusedOnBehalfOf: String? = null

    suspend fun likeVideo(id: String, like: Boolean) =
        edit(repeatable = true) { if (like) it.likeVideo(WEB_REMIX, id) else it.unlikeVideo(WEB_REMIX, id) }.map {}

    suspend fun likePlaylist(id: String, like: Boolean) =
        edit(repeatable = true) { if (like) it.likePlaylist(WEB_REMIX, id) else it.unlikePlaylist(WEB_REMIX, id) }.map {}

    suspend fun addToPlaylist(playlistId: String, videoId: String) =
        edit(repeatable = false) { it.addToPlaylist(WEB_REMIX, playlistId, videoId) }.map {}

    suspend fun removeFromPlaylist(playlistId: String, videoId: String, setVideoId: String) =
        edit(repeatable = true) { it.removePlaylistSong(WEB_REMIX, playlistId, setVideoId = setVideoId, videoId = videoId) }.map {}

    suspend fun renamePlaylist(playlistId: String, name: String) =
        edit(repeatable = true) { it.renamePlaylist(WEB_REMIX, playlistId, name) }.map {}

    suspend fun deletePlaylist(playlistId: String) =
        edit(repeatable = true) { it.deletePlaylist(WEB_REMIX, playlistId) }.map {}

    /** The new playlist's id. Private, like every playlist made here. */
    suspend fun createPlaylist(title: String): Result<String> =
        edit(repeatable = false) { it.createPlaylist(WEB_REMIX, title) }.mapCatching { body ->
            val id = json.parseToJsonElement(body).jsonObject["playlistId"] as? JsonPrimitive
            checkNotNull(id?.content?.takeIf(String::isNotBlank)) { "YouTube gave no id for the new playlist" }
        }

    /**
     * [repeatable]: doing it twice ends the same as doing it once, so a dropped connection is tried
     * again. Adding a song or making a playlist is only repeated when the request cannot have left.
     */
    private suspend fun edit(repeatable: Boolean, call: suspend (InnerTube) -> HttpResponse): Result<String> = try {
        Result.success(send(repeatable, call))
    } catch (e: CancellationException) {
        // Also thrown when the session changed under the edit. It may have arrived, so it is reported, not repeated.
        currentCoroutineContext().ensureActive()
        Result.failure(IllegalStateException("The YouTube session changed while saving", e))
    } catch (e: Exception) {
        Result.failure(e)
    }

    private suspend fun send(repeatable: Boolean, call: suspend (InnerTube) -> HttpResponse): String {
        val session = tube()
        val account = session.dataSyncId
        if (account != null && account == refusedOnBehalfOf) session.dataSyncId = null
        val first = answer(repeatable) { call(session) }
        if (first.status.isSuccess()) return first.bodyAsText()
        val text = first.bodyAsText()
        if (first.status.value == 400 && session.dataSyncId != null && "INVALID_ARGUMENT" in text) {
            session.dataSyncId = null
            val second = answer(repeatable) { call(session) }
            if (second.status.isSuccess()) {
                // Only now is the field known to be the reason
                refusedOnBehalfOf = account
                Timber.i("YouTube edits go without onBehalfOfUser for this account")
                return second.bodyAsText()
            }
            throw refused(second.status.value, second.bodyAsText())
        }
        throw refused(first.status.value, text)
    }

    /** Google's error code word, never the whole answer: it lands on screen and in the log. */
    private fun refused(status: Int, body: String) =
        EditRefusedException(status, Regex(""""status"\s*:\s*"([A-Z_]+)"""").find(body)?.groupValues?.get(1))

    private suspend fun answer(repeatable: Boolean, call: suspend () -> HttpResponse): HttpResponse {
        var wait = 500L
        repeat(TRIES - 1) {
            try {
                return call()
            } catch (e: IOException) {
                if (!repeatable && e !is ConnectException && e !is UnknownHostException) throw e
                delay(wait)
                wait *= 2
            }
        }
        return call()
    }
}
