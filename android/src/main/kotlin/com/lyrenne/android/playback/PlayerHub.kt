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
    /** When [positionMs] was read (System.nanoTime() / 1e6), for extrapolating between reports. */
    val positionAtMs: Long = 0,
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
 * the queue, so the one on screen is what plays), repeat, speed, the sleep timer,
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
    private var radioJob: Job? = null
    /** The last song autoplay already filled the queue after; set only once songs were added. */
    private var autoplayFilled: String? = null
    private var autoplayFailedAt = 0L
    /** A song played on its own or a radio: autoplay carries on under Repeat All. */
    private var openEnded = false
    /** The play order before shuffle came on, or null while not shuffled. */
    private var original: List<String>? = null
    /** The collection the queue was started from and how many of its songs joined, see [growQueue]. */
    private var source: String? = null
    private var sourceSize = 0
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
                    if (events.contains(Player.EVENT_TIMELINE_CHANGED) || events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) ||
                        (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && player.playbackState == Player.STATE_ENDED)
                    ) maybeAutoplay()
                }

                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    // The service paused at the end of the song for the sleep timer: it has done its job
                    if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && _sleep.value?.endOfSong == true) cancelSleep()
                }

                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED && _sleep.value?.endOfSong == true) cancelSleep()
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

    /**
     * Plays [queue] from [start]. With shuffle on, the chosen song plays first and the rest follow
     * shuffled, and turning shuffle off restores the list's own order. [source] names the
     * collection it is from, when more of that may still be loading.
     */
    fun playQueue(queue: List<Track>, start: Int = 0, source: String? = null) {
        val c = controller ?: return
        if (queue.isEmpty()) return
        queue.forEach { tracks[it.id] = it }
        newQueue(openEnded = queue.size == 1)
        this.source = source
        sourceSize = queue.size
        val from = start.coerceIn(0, queue.lastIndex)
        val order = if (Prefs.shuffle.value && queue.size > 1) {
            original = queue.map { it.id }
            QueueRules.shuffled(queue.size, from).map { queue[it] }
        } else queue
        c.setMediaItems(order.map { it.toMediaItem() }, if (order === queue) from else 0, 0L)
        c.prepare()
        c.play()
    }

    /** An album's or playlist's Shuffle button: turns shuffle on and starts from a random song. */
    fun playShuffled(queue: List<Track>, source: String? = null) {
        if (queue.isEmpty()) return
        Prefs.shuffle.set(true)
        playQueue(queue, kotlin.random.Random.nextInt(queue.size), source)
    }

    fun isPlayingFrom(source: String) = this.source == source

    /**
     * More of [source] has loaded; [songs] is all of it so far. When the queue was started from it,
     * the new songs join: at the end of the list, or among the songs still to come under shuffle.
     */
    fun growQueue(source: String, songs: List<Track>) {
        val c = controller ?: return
        if (this.source != source || songs.size <= sourceSize || c.mediaItemCount == 0) return
        val more = songs.drop(sourceSize)
        sourceSize = songs.size
        more.forEach { tracks[it.id] = it }
        original = original?.plus(more.map { it.id })
        val cur = c.currentMediaItemIndex
        val end = QueueRules.addIndex(List(c.mediaItemCount) { c.getMediaItemAt(it).mediaId }, cur, autoplayIds)
        val items = more.map { it.toMediaItem() }
        if (original == null) return c.addMediaItems(end, items)
        c.replaceMediaItems(cur + 1, end, ((cur + 1 until end).map { c.getMediaItemAt(it) } + items).shuffled())
    }

    /** Puts songs back at [index], for Undo. */
    fun insertAt(index: Int, tracks: List<Track>) {
        val c = controller ?: return
        if (tracks.isEmpty()) return
        tracks.forEach { this.tracks[it.id] = it }
        c.addMediaItems(index.coerceIn(0, c.mediaItemCount), tracks.map { it.toMediaItem() })
    }

    private fun newQueue(openEnded: Boolean) {
        generation++
        autoplayIds.clear()
        autoplayJob?.cancel()
        radioJob?.cancel()
        autoplayFilled = null
        autoplayFailedAt = 0L
        original = null
        source = null
        this.openEnded = openEnded
    }

    fun togglePlay() = controller?.run { if (isPlaying) pause() else play() }
    fun pause() = controller?.pause()
    fun next() = controller?.seekToNextMediaItem()
    fun previous() = controller?.seekToPrevious()
    fun seekTo(ms: Long) = controller?.seekTo(ms)

    /** Ends the session: stops the song and empties the queue, so the player and its notification go away. */
    fun close() {
        val c = controller ?: return
        newQueue(openEnded = false)
        cancelSleep()
        c.stop()
        c.clearMediaItems()
    }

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
        source = null // cleared: the rest of a list still loading stays out too
        val from = c.currentMediaItemIndex + 1
        if (from < c.mediaItemCount) c.removeMediaItems(from, c.mediaItemCount)
    }

    /**
     * On: the whole list at random after the playing song, songs from before it too. Off: the
     * list's own order again, going on from the playing song. That song plays on untouched.
     */
    fun toggleShuffle() {
        val c = controller ?: return
        val turnOn = !Prefs.shuffle.value
        Prefs.shuffle.set(turnOn)
        val size = c.mediaItemCount
        val cur = c.currentMediaItemIndex
        val items = List(size) { c.getMediaItemAt(it) }
        val ids = items.map { it.mediaId }
        // Off with no order to go back to (a queue restored after a restart): leave it as it is
        val order = when {
            cur !in items.indices -> null
            turnOn -> QueueRules.shuffled(size, cur, ids.indices.filterTo(HashSet()) { ids[it] in autoplayIds })
            else -> original?.let { QueueRules.unshuffled(ids, it) }
        }
        original = if (turnOn) ids else null
        if (order != null && size > 1) {
            val at = order.indexOf(cur)
            // Behind the playing song first, so it is never last for a moment and sets off autoplay
            c.replaceMediaItems(cur + 1, size, order.drop(at + 1).map { items[it] })
            c.replaceMediaItems(0, cur, order.take(at).map { items[it] })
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
        if (_sleep.value?.endOfSong == true) pauseAtEnd(false)
        sleepJob?.cancel()
        val ends = System.currentTimeMillis() + minutes * 60_000L
        _sleep.value = SleepTimer(endsAtMs = ends)
        sleepJob = scope.launch {
            delay(minutes * 60_000L)
            controller?.pause()
            _sleep.value = null
        }
    }

    /** Pauses when this song ends, Repeat One included: the player does it, to the millisecond. */
    fun sleepAtEndOfSong() {
        sleepJob?.cancel()
        _sleep.value = SleepTimer(endOfSong = true)
        pauseAtEnd(true)
    }

    fun cancelSleep() {
        sleepJob?.cancel()
        if (_sleep.value?.endOfSong == true) pauseAtEnd(false)
        _sleep.value = null
    }

    private fun pauseAtEnd(on: Boolean) {
        controller?.sendCustomCommand(
            androidx.media3.session.SessionCommand(PlaybackService.PAUSE_AT_END, android.os.Bundle.EMPTY),
            android.os.Bundle().apply { putBoolean(PlaybackService.PAUSE_AT_END, on) },
        )
    }

    // ------------------------------------------------------------ Radio and autoplay

    /** Plays [track] at once, then fills the queue with its radio. A radio the listener asked for. */
    fun startRadio(track: Track) {
        playQueue(listOf(track))
        openEnded = true
        // Autoplay must not fetch the same radio alongside and flag it as its own picks
        autoplayFilled = track.id
        val gen = generation
        radioJob = scope.launch {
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
        if (seed == autoplayFilled || autoplayJob?.isActive == true || radioJob?.isActive == true) return
        // A failed fetch is tried again on the next chance (song change, queue end), not in a loop
        val ended = c.playbackState == Player.STATE_ENDED
        if (!ended && System.currentTimeMillis() - autoplayFailedAt < 10_000) return
        val gen = generation
        autoplayJob = scope.launch {
            val more = radioFor(seed)
            if (gen != generation) return@launch
            val ctl = controller ?: return@launch
            val add = QueueRules.radioAdditions(queue.map { it.id }, more)
            if (add.isEmpty()) { autoplayFailedAt = System.currentTimeMillis(); return@launch }
            autoplayFilled = seed
            add.forEach { tracks[it.id] = it; autoplayIds += it.id }
            val before = ctl.mediaItemCount
            ctl.addMediaItems(add.map { it.toMediaItem() })
            // The queue had already run out while the fetch was on its way: carry on
            if (ctl.playbackState == Player.STATE_ENDED) { ctl.seekToDefaultPosition(before); ctl.play() }
            Timber.i("Autoplay: ${add.size} songs after $seed")
        }
    }

    private suspend fun radioFor(id: String): List<Track> = withContext(Dispatchers.IO) {
        if (com.lyrenne.android.ui.PlaySource.offline()) return@withContext emptyList()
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
            positionAtMs = System.nanoTime() / 1_000_000,
            durationMs = c.duration.takeIf { it > 0 } ?: id?.let { tracks[it]?.durationMs } ?: 0,
            error = c.playerError?.let { e ->
                // Signed out, YouTube's CDN refuses most streams (HTTP 403) from many networks. The
                // controller gets the error over a binder, so the code survives and the cause may not
                if (e.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
                    e.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                ) {
                    if (YouTube.cookie == null) "YouTube refused this song signed out. Sign in to play it."
                    else if (com.lyrenne.android.auth.Session.expired.value) "${com.lyrenne.android.download.Downloads.EXPIRED}."
                    else "YouTube refused this song. Try again in a moment."
                } else "Could not play this song (${e.errorCodeName})"
            },
            queue = queue,
            queueIndex = index,
            volume = if (c.isCommandAvailable(Player.COMMAND_GET_VOLUME)) c.volume else Prefs.playerVolume.value,
            shuffle = Prefs.shuffle.value,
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
                .setArtworkUri(com.lyrenne.android.art.ArtUrl.sized(artUrl, LOCK_SCREEN_ART_PX)?.toUri())
                .build()
        )
        .build()

    /** The notification, lock screen and any other media session reader get a cover this big, not the list's thumbnail. */
    private const val LOCK_SCREEN_ART_PX = 544
}
