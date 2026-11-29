package com.lyrenne.desktop.sync

import com.lyrenne.desktop.auth.AuthManager
import com.lyrenne.desktop.playback.DesktopPlayer
import com.lyrenne.desktop.settings.PreferencesManager
import com.lyrenne.desktop.sound.listenbrainz.PodcastEpisodes
import com.lyrenne.desktop.sound.listenbrainz.ScrobbleTracker
import com.metrolist.innertube.NewPipeUtils
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.YouTubeClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Lets through at most [maxPerHour] reports in any hour and never two within [minGapMs]. Nobody
 * listens faster than that, so anything it stops is a bug upstream (a loop, a replayed queue),
 * and a bug must not be able to pour plays into somebody's Google account.
 */
class ReportGate(private val maxPerHour: Int = 40, private val minGapMs: Long = 15_000L) {
    private val sent = ArrayDeque<Long>()

    @Synchronized
    fun allow(nowMs: Long): Boolean {
        while (sent.isNotEmpty() && nowMs - sent.first() >= 3_600_000L) sent.removeFirst()
        if (sent.size >= maxPerHour) return false
        if (sent.isNotEmpty() && nowMs - sent.last() < minGapMs) return false
        sent.addLast(nowMs)
        return true
    }
}

/**
 * Tells YouTube a song was played here, so it lands in the account's history beside plays from
 * the phone. That history is what YouTube's recommendations, and Lyrenne's own Mix, learn from.
 * Without this, only devices running an app that reports (the Android app does) are counted.
 *
 * It is the request the YouTube Music web player makes for every song: read the song's
 * `videostatsPlaybackUrl` from a WEB_REMIX player response, then GET it. Kept deliberately tame,
 * since it writes to a Google account:
 *
 * - **Off until switched on** (`reportPlaysToYouTube`), and never while Pause listen history is on.
 * - **A real listen only**: the same rule ListenBrainz gets, half the song or four minutes heard
 *   ([ScrobbleTracker]), so skipping through a queue reports nothing.
 * - **One try.** A report that fails is dropped, never queued: a batch of old plays arriving at
 *   once is exactly what does not look like a person listening.
 * - **Nothing from the past.** Plays from before the switch are never sent.
 * - **[ReportGate]** as a fuse behind all of that.
 * - Podcast episodes are left to YouTube's own clients.
 */
object PlayReporter {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val gate = ReportGate()

    /** The song's playback tracking URL. Swapped out by tests. */
    internal var trackingUrlFor: suspend (videoId: String) -> String? = { id ->
        val client = YouTubeClient.WEB_REMIX
        val timestamp = if (client.useSignatureTimestamp) NewPipeUtils.getSignatureTimestamp(id).getOrNull() else null
        YouTube.player(id, client = client, signatureTimestamp = timestamp)
            .getOrNull()?.playbackTracking?.videostatsPlaybackUrl?.baseUrl
    }

    /** Sends the report. Swapped out by tests. */
    internal var send: suspend (url: String) -> Boolean = { url ->
        YouTube.registerPlayback(playbackTracking = url).isSuccess
    }

    fun initialize(player: DesktopPlayer) {
        scope.launch {
            val tracker = ScrobbleTracker()
            player.state.collect { s ->
                tracker.onState(s.currentSong, s.isPlaying, s.position, s.duration, System.currentTimeMillis())
                    .filterIsInstance<ScrobbleTracker.Event.Listen>()
                    .forEach { scope.launch { report(it.song.id) } }
            }
        }
    }

    /** True when [videoId] was reported. */
    internal suspend fun report(videoId: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val prefs = PreferencesManager.preferences.value
        if (!prefs.reportPlaysToYouTube || prefs.pauseListenHistory) return false
        if (!AuthManager.authState.value.isLoggedIn || PodcastEpisodes.contains(videoId)) return false
        if (!gate.allow(nowMs)) {
            Timber.w("Play not reported to YouTube: over the hourly limit or too soon after the last")
            return false
        }
        return try {
            val url = trackingUrlFor(videoId)
            if (url == null) {
                Timber.i("Play not reported to YouTube: no tracking URL for $videoId")
                false
            } else send(url).also { Timber.i("Play of $videoId reported to YouTube: $it") }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w("Play not reported to YouTube: ${e.message}")
            false
        }
    }
}
