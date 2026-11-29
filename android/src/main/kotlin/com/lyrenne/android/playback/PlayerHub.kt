package com.lyrenne.android.playback

import android.content.ComponentName
import android.content.Context
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch

/** A song as the UI and every hardware surface see it. Durations in ms. */
data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val artUrl: String?,
    val durationMs: Long,
)

data class NowPlaying(
    val track: Track? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    /** Why the current song is not playing, in words a listener can act on. */
    val error: String? = null,
)

/**
 * The app-wide view of the player, shared by the phone UI, the second screen, Glyph lights and
 * anything else that shows playback. One MediaController, one StateFlow; position is polled at
 * 5 Hz only while playing, and surfaces that need smoother motion extrapolate between reports.
 */
object PlayerHub {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow(NowPlaying())
    val state: StateFlow<NowPlaying> = _state.asStateFlow()
    private var controller: MediaController? = null
    private val tracks = mutableMapOf<String, Track>()

    private var connecting = false

    /** Main thread. Safe to call from every surface: the first call connects, the rest wait on it. */
    fun connect(context: Context) {
        // The controller arrives asynchronously, and the activity, the tile, the Glyph Toy and the
        // service's own lyric surfaces may all ask within that window: one controller, not several
        if (controller != null || connecting) return
        connecting = true
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        scope.launch {
            val c = runCatching { MediaController.Builder(context, token).buildAsync().await() }
                .also { connecting = false }
                .getOrNull() ?: return@launch
            controller = c
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = publish()
            })
            publish()
            while (true) {
                if (c.isPlaying) publish()
                delay(200)
            }
        }
    }

    fun playQueue(queue: List<Track>, start: Int = 0) {
        val c = controller ?: return
        queue.forEach { tracks[it.id] = it }
        c.setMediaItems(queue.map { it.toMediaItem() }, start, 0L)
        c.prepare()
        c.play()
    }

    fun togglePlay() = controller?.run { if (isPlaying) pause() else play() }
    fun next() = controller?.seekToNextMediaItem()
    fun previous() = controller?.seekToPrevious()
    fun seekTo(ms: Long) = controller?.seekTo(ms)

    private fun publish() {
        val c = controller ?: return
        val id = c.currentMediaItem?.mediaId
        _state.value = NowPlaying(
            track = id?.let { tracks[it] },
            isPlaying = c.isPlaying,
            positionMs = c.currentPosition.coerceAtLeast(0),
            durationMs = c.duration.takeIf { it > 0 } ?: id?.let { tracks[it]?.durationMs } ?: 0,
            error = c.playerError?.let { e ->
                // Signed out, YouTube's CDN refuses most streams (HTTP 403) from many networks. The
                // controller gets the error over a binder, so the code survives and the cause may not
                if (e.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
                    e.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                ) {
                    if (com.metrolist.innertube.YouTube.cookie == null) "YouTube refused this song signed out. Sign in to play it."
                    else "YouTube refused this song. Try again in a moment."
                } else "Could not play this song (${e.errorCodeName})"
            },
        )
    }

    private fun Track.toMediaItem() = MediaItem.Builder()
        .setMediaId(id)
        .setUri(PlaybackService.uriFor(id))
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setArtworkUri(artUrl?.toUri())
                .build()
        )
        .build()
}
