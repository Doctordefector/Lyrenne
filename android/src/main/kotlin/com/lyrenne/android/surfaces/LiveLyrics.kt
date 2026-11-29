package com.lyrenne.android.surfaces

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import com.lyrenne.android.R
import com.lyrenne.android.lyrics.LyricsRepository
import com.lyrenne.android.lyrics.LyricsState
import com.lyrenne.android.lyrics.lineAt
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.settings.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import timber.log.Timber

/** What the Live Update shows. Holds no position, so it only changes when the line does. */
data class LiveLine(
    val songId: String,
    val title: String,
    val artist: String,
    /** Index into the song's lines, -1 before the first one is sung. */
    val index: Int,
    val text: String,
)

/**
 * The line being sung as an Android 16 Live Update: on the lock screen, at the top of the shade and
 * as a status bar chip. A notification of its own, because the media notification is MediaStyle and
 * MediaStyle is never promoted. Opt-in ([Prefs.liveLyrics]); Play policy frowns on this for music
 * apps, and Lyrenne is not on Play.
 *
 * Posted only when the line changes, never per position report. The chip counts the song's elapsed
 * time by itself (a chronometer anchored at the song's start), so it needs no updates either.
 * Removed on pause, on stop, when the setting goes off, and when the song has no synced lyrics.
 */
object LiveLyrics {
    private const val CHANNEL = "live_lyrics"
    private const val NOTIFICATION_ID = 0x4C59 // "LY"
    /** A small lead, so the line appears as it starts rather than a 200 ms poll after. */
    private const val LEAD_MS = 150L

    fun start(context: Context, scope: CoroutineScope) {
        if (Build.VERSION.SDK_INT < 36) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        scope.launch {
            combine(Prefs.liveLyrics.flow, PlayerHub.state, LyricsRepository.state) { on, now, lyrics ->
                if (on) liveLineOf(now, lyrics) else null
            }
                .distinctUntilChanged()
                .collect { line -> if (line == null) nm.cancel(NOTIFICATION_ID) else post(context, nm, line) }
        }
    }

    fun cancel(context: Context) {
        if (Build.VERSION.SDK_INT < 36) return
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
    }

    /** Null when nothing should show: paused, no song, or no synced lyrics for this song yet. */
    fun liveLineOf(now: NowPlaying, lyrics: LyricsState): LiveLine? {
        val track = now.track ?: return null
        if (!now.isPlaying || lyrics.songId != track.id) return null
        val lines = lyrics.lines?.takeIf { it.isNotEmpty() } ?: return null
        val index = lines.lineAt(now.positionMs + LEAD_MS)
        val text = when {
            index < 0 -> track.artist
            else -> lines[index].text.trim().ifEmpty { "♪" } // an instrumental gap: a note
        }
        return LiveLine(track.id, track.title, track.artist, index, text)
    }

    private fun post(context: Context, nm: NotificationManager, line: LiveLine) {
        if (!nm.areNotificationsEnabled()) return
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                // Default importance: promoted notifications may not sit in a MIN channel. Silent,
                // or every new line would chime
                NotificationChannel(CHANNEL, "Live lyrics", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "The line being sung, on the lock screen and in the status bar"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
            )
        }
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val positionMs = PlayerHub.state.value.positionMs
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_lyrenne_note)
            .setContentTitle(line.title)
            .setContentText(line.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(line.text))
            .setSubText(line.artist)
            .setContentIntent(open)
            // What a Live Update requires: ongoing, a title, no custom views, not colorized
            .setOngoing(true)
            .setColorized(false)
            // Silent through the channel rather than setSilent, which NotificationCompat implements
            // by putting the notification in a group of its own; a Live Update wants no grouping
            .setOnlyAlertOnce(true)
            .setUsesChronometer(true)
            .setWhen(System.currentTimeMillis() - positionMs)
            .setShowWhen(true)
            .setRequestPromotedOngoing(true)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, notification) }
            .onFailure { Timber.w("Live lyrics: ${it.message}") }
    }
}
