package com.lyrenne.android.library

import com.metrolist.innertube.YouTube
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * The listener's own playlist covers, kept on YouTube so every device shows them (desktop
 * `PlaylistCovers`). The picture goes to YouTube first and shows here only once YouTube took it.
 */
object PlaylistCovers {
    /** YouTube's playlist listing can carry the old cover for a while after a change. */
    private const val LISTING_LAG_MS = 120_000L

    data class Changed(val url: String?, val at: Long)

    // On the app's scope: leaving the page mid-upload must not cut it off
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _changed = MutableStateFlow<Map<String, Changed>>(emptyMap())
    /** Covers changed here this session, by playlist id. */
    val changed: StateFlow<Map<String, Changed>> = _changed.asStateFlow()

    private val _busy = MutableStateFlow<Set<String>>(emptySet())
    val busy: StateFlow<Set<String>> = _busy.asStateFlow()

    /** YouTube names a cover someone chose this way; one made from the songs is named otherwise. */
    fun isCustom(url: String?) = url != null && "studio_square_thumbnail" in url

    /** The cover to show for [id] when YouTube's listing says [listed]. */
    fun shown(id: String, listed: String?, changed: Map<String, Changed>, now: Long = System.currentTimeMillis()): String? {
        val c = changed[id] ?: return listed
        return if (now - c.at < LISTING_LAG_MS) c.url ?: listed else listed
    }

    fun set(id: String, jpeg: ByteArray, done: (Boolean) -> Unit) = change(id, done) { YouTube.uploadCustomThumbnailLink(id, jpeg) }

    /** Back to the cover made from the playlist's songs. */
    fun remove(id: String, done: (Boolean) -> Unit) = change(id, done) { YouTube.removeThumbnailPlaylist(id) }

    private fun change(id: String, done: (Boolean) -> Unit, send: suspend () -> Result<String?>) {
        // One change per playlist at a time, or a slow first upload could land over the second
        if (id in _busy.value) return
        _busy.update { it + id }
        scope.launch {
            val result = send()
            result.onSuccess { answered ->
                // The answer usually carries the new cover; when it does not, the playlist itself has it
                val url = answered ?: YouTube.playlist(id).getOrNull()?.playlist?.thumbnail?.ifBlank { null }
                _changed.update { it + (id to Changed(url, System.currentTimeMillis())) }
            }.onFailure { Timber.w("Cover of $id not changed: $it") }
            _busy.update { it - id }
            launch(Dispatchers.Main) { done(result.isSuccess) }
        }
    }
}
