package com.lyrenne.android.playback

import android.content.ComponentName
import android.content.Context
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.lyrenne.android.settings.Prefs
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.WatchEndpoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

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
    /** Everything queued, in the order it will play, and the playing item's index or -1. */
    val queue: List<Track> = emptyList(),
    val queueIndex: Int = -1,
    /** Lyrenne's own volume, 0..1. */
    val volume: Float = 1f,
    val shuffle: Boolean = false,
    val repeat: Repeat = Repeat.Off,
    val speed: Float = 1f,
    /** Index of the first autoplay pick after the current song, or -1. */
    val autoplayStart: Int = -1,
)

/** The sleep timer: pause at [endsAtMs] (wall clock), or when the current song ends. */
data class SleepTimer(val endsAtMs: Long? = null, val endOfSong: Boolean = false)

/**
 * The app-wide view of the player, shared by the phone UI, the second screen, Glyph lights and
 * anything else that shows playback. One MediaController, one StateFlow; position is polled at
 * 5 Hz only while playing, and surfaces that need smoother motion extrapolate between reports.
 *
 * Also the queue's owner: play next, add to queue, reorder, remove, shuffle (which really reorders
 * the songs still to come, so the queue on screen is what plays), repeat, speed, the sleep timer,
 * Start radio and autoplay ([QueueRules]).
 */
object PlayerHub {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow(NowPlaying())
    val state: StateFlow<NowPlaying> = _state.asStateFlow()
    private val _sleep = MutableStateFlow<SleepTimer?>(null)
    val sleep: StateFlow<SleepTimer?> = _sleep.asStateFlow()
    private var controller: MediaController? = null
    private val tracks = mutableMapOf<String, Track>()
    private var queue: List<Track> = emptyList()
    // The controller arrives asynchronously, and the activity, the service (deck, lyric surfaces),
    // the tile and the Glyph Toy may all ask within that window: one controller, not several,
    // each with its own poll loop
    private var connecting = false

    // Autoplay: picks are flagged so songs the listener adds go in front of them; the generation
    // drops a slow radio fetch once the queue it was for has been replaced
    private val autoplayIds = mutableSetOf<String>()
    private var generation = 0
    private var autoplayJob: Job? = null
    private var autoplaySeed: String? = null
    /** A song played on its own or a radio: autoplay carries on under Repeat All. */
    private var openEnded = false
    /** The play order before shuffle came on, or null while not shuffled. */
    private var original: List<String>? = null
    private var sleepJob: Job? = null

    /** Main thread. Safe to call from every surface: the first call connects, the rest wait on it. */
    fun connect(context: Context) {
        if (controller != null || connecting) return
        connecting = true
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        scope.launch {
            val c = runCatching { MediaController.Builder(context, token).buildAsync().await() }
                .also { connecting = false }
                .getOrNull() ?: return@launch
            controller = c
            c.repeatMode = Prefs.repeatMode.value.coerceIn(0, 2)
            c.setPlaybackSpeed(Prefs.playbackSpeed.value)
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    // Rebuilt only when the playlist changes, not on every 5 Hz position report,
                    // so surfaces keep the same list instance and skip diffing it
                    if (events.contains(Player.EVENT_TIMELINE_CHANGED)) readQueue()
                    publish()
                    if (events.contains(Player.EVENT_TIMELINE_CHANGED) || events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) maybeAutoplay()
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && _sleep.value?.endOfSong == true) {
                        controller?.pause()
                        cancelSleep()
                    }
                }
            })
            readQueue()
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
        newQueue(openEnded = queue.size == 1)
        c.setMediaItems(queue.map { it.toMediaItem() }, start, 0L)
        c.prepare()
        c.play()
    }

    private fun newQueue(openEnded: Boolean) {
        generation++
        autoplayIds.clear()
        autoplayJob?.cancel()
        autoplaySeed = null
        original = null
        this.openEnded = openEnded
    }

    fun togglePlay() = controller?.run { if (isPlaying) pause() else play() }
    fun pause() = controller?.pause()
    fun next() = controller?.seekToNextMediaItem()
    fun previous() = controller?.seekToPrevious()
    fun seekTo(ms: Long) = controller?.seekTo(ms)

    /** Seeks relative to where the player really is, so quick repeated taps add up. */
    fun seekBy(deltaMs: Long) = controller?.run {
        val end = duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        seekTo((currentPosition + deltaMs).coerceIn(0, end))
    }

    /** Jumps to item [index] of [NowPlaying.queue] and plays it. */
    fun playAt(index: Int) {
        val c = controller ?: return
        if (index !in 0 until c.mediaItemCount) return
        c.seekToDefaultPosition(index)
        c.play()
    }

    // ------------------------------------------------------------ Queue editing

    /** Puts [tracks] straight after the current song (or starts them when nothing is queued). */
    fun playNext(tracks: List<Track>) {
        val c = controller ?: return
        if (tracks.isEmpty()) return
        if (c.mediaItemCount == 0) return playQueue(tracks)
        tracks.forEach { this.tracks[it.id] = it }
        c.addMediaItems(QueueRules.nextIndex(c.currentMediaItemIndex, c.mediaItemCount), tracks.map { it.toMediaItem() })
    }

    /** Adds [tracks] to the queue, in front of autoplay's picks. */
    fun addToQueue(tracks: List<Track>) {
        val c = controller ?: return
        if (tracks.isEmpty()) return
        if (c.mediaItemCount == 0) return playQueue(tracks)
        tracks.forEach { this.tracks[it.id] = it }
        val ids = queue.map { it.id }
        c.addMediaItems(QueueRules.addIndex(ids, c.currentMediaItemIndex, autoplayIds), tracks.map { it.toMediaItem() })
    }

    fun removeAt(index: Int) {
        val c = controller ?: return
        if (index !in 0 until c.mediaItemCount) return
        c.removeMediaItem(index)
    }

    /** Moves a queued song. One moved by hand is the listener's pick now, not autoplay's. */
    fun move(from: Int, to: Int) {
        val c = controller ?: return
        if (from !in 0 until c.mediaItemCount || to !in 0 until c.mediaItemCount || from == to) return
        autoplayIds.remove(c.getMediaItemAt(from).mediaId)
        c.moveMediaItem(from, to)
    }

    /** Removes every song after the current one. */
    fun clearUpcoming() {
        val c = controller ?: return
        val from = c.currentMediaItemIndex + 1
        if (from < c.mediaItemCount) c.removeMediaItems(from, c.mediaItemCount)
    }

    fun toggleShuffle() {
        val c = controller ?: return
        val cur = c.currentMediaItemIndex
        val upcoming = (cur + 1 until c.mediaItemCount).map { c.getMediaItemAt(it) }
        val reordered = if (original == null) {
            original = List(c.mediaItemCount) { c.getMediaItemAt(it).mediaId }
            QueueRules.shuffleUpcoming(c.mediaItemCount, cur).map { c.getMediaItemAt(it) }
        } else {
            val byId = upcoming.associateBy { it.mediaId }
            val order = QueueRules.unshuffle(upcoming.map { it.mediaId }, original.orEmpty())
            original = null
            order.mapNotNull { byId[it] }
        }
        if (upcoming.isNotEmpty()) {
            c.removeMediaItems(cur + 1, c.mediaItemCount)
            c.addMediaItems(cur + 1, reordered)
        }
        publish()
    }

    fun cycleRepeat() {
        val c = controller ?: return
        val next = when (Repeat.entries[c.repeatMode.coerceIn(0, 2)]) {
            Repeat.Off -> Repeat.All
            Repeat.All -> Repeat.One
            Repeat.One -> Repeat.Off
        }
        c.repeatMode = next.ordinal
        Prefs.repeatMode.set(next.ordinal)
        publish()
    }

    fun setSpeed(speed: Float) {
        val s = speed.coerceIn(0.25f, 3f)
        Prefs.playbackSpeed.set(s)
        controller?.setPlaybackSpeed(s)
        publish()
    }

    // ------------------------------------------------------------ Sleep timer

    fun sleepIn(minutes: Int) {
        sleepJob?.cancel()
        val ends = System.currentTimeMillis() + minutes * 60_000L
        _sleep.value = SleepTimer(endsAtMs = ends)
        sleepJob = scope.launch {
            delay(minutes * 60_000L)
            controller?.pause()
            _sleep.value = null
        }
    }

    fun sleepAtEndOfSong() {
        sleepJob?.cancel()
        _sleep.value = SleepTimer(endOfSong = true)
    }

    fun cancelSleep() {
        sleepJob?.cancel()
        _sleep.value = null
    }

    // ------------------------------------------------------------ Radio and autoplay

    /** Plays [track] at once, then fills the queue with its radio. A radio the listener asked for. */
    fun startRadio(track: Track) {
        playQueue(listOf(track))
        openEnded = true
        val gen = generation
        scope.launch {
            val more = radioFor(track.id)
            if (gen != generation) return@launch
            val c = controller ?: return@launch
            val add = QueueRules.radioAdditions(queue.map { it.id }, more)
            add.forEach { tracks[it.id] = it }
            c.addMediaItems(add.map { it.toMediaItem() })
        }
    }

    /** Turning autoplay off removes its picks still to come; played ones stay as history. */
    fun setAutoplay(enabled: Boolean) {
        Prefs.autoplay.set(enabled)
        if (enabled) return maybeAutoplay()
        val c = controller ?: return
        autoplayJob?.cancel()
        for (i in c.mediaItemCount - 1 downTo c.currentMediaItemIndex + 1) {
            if (c.getMediaItemAt(i).mediaId in autoplayIds) c.removeMediaItem(i)
        }
        autoplayIds.clear()
    }

    private fun maybeAutoplay() {
        val c = controller ?: return
        val repeat = Repeat.entries[c.repeatMode.coerceIn(0, 2)]
        if (!QueueRules.shouldAutoplay(Prefs.autoplay.value, c.currentMediaItemIndex, c.mediaItemCount, repeat, openEnded)) return
        // A fresh radio of the last song every time: paging one radio mostly repeats itself
        val seed = c.getMediaItemAt(c.mediaItemCount - 1).mediaId
        if (seed == autoplaySeed) return
        autoplaySeed = seed
        val gen = generation
        autoplayJob = scope.launch {
            val more = radioFor(seed)
            if (gen != generation) return@launch
            val ctl = controller ?: return@launch
            val add = QueueRules.radioAdditions(queue.map { it.id }, more)
            if (add.isEmpty()) return@launch
            add.forEach { tracks[it.id] = it; autoplayIds += it.id }
            ctl.addMediaItems(add.map { it.toMediaItem() })
            Timber.i("Autoplay: ${add.size} songs after $seed")
        }
    }

    private suspend fun radioFor(id: String): List<Track> = withContext(Dispatchers.IO) {
        YouTube.next(WatchEndpoint(videoId = id, playlistId = "RDAMVM$id")).getOrNull()?.items.orEmpty()
            .map { with(com.lyrenne.android.ui.Catalog) { it.toTrack() } }
            .filter { it.id != id }
    }

    /**
     * Lyrenne's own volume, 0..1, kept across restarts. It multiplies with the system volume; on an
     * AYN Thor it is the only volume the bottom screen's deck can change, since AYN's separate gain
     * for that screen ignores the volume keys.
     */
    fun setVolume(volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        Prefs.playerVolume.set(v)
        val c = controller ?: return
        if (c.isCommandAvailable(Player.COMMAND_SET_VOLUME)) c.volume = v
        publish()
    }

    private fun publish() {
        val c = controller ?: return
        val id = c.currentMediaItem?.mediaId
        val index = queueIndexOf(c.currentMediaItemIndex, queue.size)
        _state.value = NowPlaying(
            track = id?.let { tracks[it] } ?: queue.getOrNull(index),
            isPlaying = c.isPlaying,
            positionMs = c.currentPosition.coerceAtLeast(0),
            durationMs = c.duration.takeIf { it > 0 } ?: id?.let { tracks[it]?.durationMs } ?: 0,
            error = c.playerError?.let { e ->
                // Signed out, YouTube's CDN refuses most streams (HTTP 403) from many networks. The
                // controller gets the error over a binder, so the code survives and the cause may not
                if (e.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
                    e.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                ) {
                    if (YouTube.cookie == null) "YouTube refused this song signed out. Sign in to play it."
                    else "YouTube refused this song. Try again in a moment."
                } else "Could not play this song (${e.errorCodeName})"
            },
            queue = queue,
            queueIndex = index,
            volume = if (c.isCommandAvailable(Player.COMMAND_GET_VOLUME)) c.volume else Prefs.playerVolume.value,
            shuffle = original != null,
            repeat = Repeat.entries[c.repeatMode.coerceIn(0, 2)],
            speed = c.playbackParameters.speed,
            autoplayStart = QueueRules.autoplayStart(queue.map { it.id }, index, autoplayIds),
        )
    }

    private fun readQueue() {
        val c = controller ?: return
        queue = queueTracks(
            List(c.mediaItemCount) { i ->
                val item = c.getMediaItemAt(i)
                QueueEntry(
                    mediaId = item.mediaId,
                    title = item.mediaMetadata.title?.toString(),
                    artist = item.mediaMetadata.artist?.toString(),
                    artUrl = item.mediaMetadata.artworkUri?.toString(),
                )
            },
            tracks,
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
