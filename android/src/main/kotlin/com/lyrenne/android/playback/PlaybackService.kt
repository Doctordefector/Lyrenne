package com.lyrenne.android.playback

import android.app.PendingIntent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import android.content.Context
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.lyrenne.android.audio.AudioTap
import com.lyrenne.android.glyph.GlyphShow
import com.lyrenne.android.hardware.DeviceProfile
import com.lyrenne.android.screens.deck.DeckPresenter
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * The one player. Media items carry `lyrenne://song/<videoId>`; the stream is resolved only when
 * ExoPlayer actually opens the item, on its loader thread, so a long queue costs nothing up front.
 * A resolved URL is reused for 30 minutes (YouTube's expire after about 6 hours). A downloaded song
 * never reaches the network: its file wins.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val resolved = ConcurrentHashMap<String, Pair<ResolvedStream, Long>>()
    /** Per song, the clients whose URL the player was refused; the next resolve skips them. */
    private val refused = ConcurrentHashMap<String, Set<String>>()

    override fun onCreate() {
        super.onCreate()
        val upstream = DefaultDataSource.Factory(this, OkHttpDataSource.Factory(OkHttpClient()))
        val resolving = ResolvingDataSource.Factory(upstream) { spec ->
            val id = videoIdOf(spec.uri) ?: return@Factory spec
            // A downloaded song plays from the phone wherever it is queued, online or not
            com.lyrenne.android.download.Downloads.fileFor(id)?.let { return@Factory spec.withUri(Uri.fromFile(it)) }
            val now = System.currentTimeMillis()
            val stream = resolved[id]?.takeIf { now - it.second < 30 * 60_000 }?.first
                ?: runBlocking { StreamResolver.resolve(id, refused[id].orEmpty()) }?.also { resolved[id] = it to now }
                ?: throw IOException("No playable stream for $id")
            // The CDN refuses a URL fetched with another client's User-Agent (HTTP 403)
            spec.withUri(Uri.parse(stream.url)).withAdditionalHeaders(mapOf("User-Agent" to stream.userAgent))
        }
        // Our own decoded audio passes AudioTap on its way to the sink, with its media time, which
        // is what the Glyph lights dance to
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                AudioTap.wrap(
                    DefaultAudioSink.Builder(context)
                        .setEnableFloatOutput(enableFloatOutput)
                        .build()
                )
        }
        val player = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(resolving))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                // On a dual-screen handheld the music usually plays beside a game on the other
                // screen. Taking audio focus there pauses or mutes the game, which is the clash Thor
                // owners report with YouTube on the bottom screen, so Lyrenne mixes in instead.
                /* handleAudioFocus = */ !DeviceProfile.current.value.isDualScreenHandheld,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        // Applied here as well as by PlayerHub, so playback the system resumes without our UI keeps it
        player.volume = com.lyrenne.android.settings.Prefs.playerVolume.value
        player.addListener(object : androidx.media3.common.Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) = recover(player, error)
        })
        com.lyrenne.android.audio.Eq.attach(player)
        session = MediaSession.Builder(this, player).setCallback(object : MediaSession.Callback {
            // One command of our own: the sleep timer's "end of song", which needs ExoPlayer's
            // pause-at-end that a MediaController cannot reach
            override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
                MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(
                        MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                            .add(androidx.media3.session.SessionCommand(PAUSE_AT_END, android.os.Bundle.EMPTY)).build()
                    )
                    .build()

            override fun onCustomCommand(
                session: MediaSession, controller: MediaSession.ControllerInfo,
                customCommand: androidx.media3.session.SessionCommand, args: android.os.Bundle,
            ): com.google.common.util.concurrent.ListenableFuture<androidx.media3.session.SessionResult> {
                if (customCommand.customAction == PAUSE_AT_END) {
                    player.pauseAtEndOfMediaItems = args.getBoolean(PAUSE_AT_END)
                    return com.google.common.util.concurrent.Futures.immediateFuture(androidx.media3.session.SessionResult(androidx.media3.session.SessionResult.RESULT_SUCCESS))
                }
                return super.onCustomCommand(session, controller, customCommand, args)
            }
        }).apply {
            // What a tap on the system's media player opens; without it the tap does nothing
            packageManager.getLaunchIntentForPackage(packageName)?.let {
                setSessionActivity(PendingIntent.getActivity(this@PlaybackService, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }
        }.build()
        // Our lyre in the notification's corner, not Media3's generic play glyph
        setMediaNotificationProvider(
            androidx.media3.session.DefaultMediaNotificationProvider.Builder(this).build().apply {
                setSmallIcon(com.lyrenne.android.R.drawable.ic_stat_lyrenne)
            }
        )
        if (DeviceProfile.current.value.isNothing && com.lyrenne.android.settings.Prefs.glyphShow.value) GlyphShow.start(this)
        // From the service, not an activity, so the deck reaches the other screen even when the
        // main UI was never opened (playback resumed from the notification or a headset)
        DeckPresenter.start(this)
        com.lyrenne.android.surfaces.SystemSurfaces.start(this)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    /**
     * A refused stream (HTTP 403 and friends) is dropped from the cache, so the URL that failed is
     * never handed to the player again, and the song is retried once through the other clients,
     * from where it stopped. Without this a refused URL stayed cached for 30 minutes and every
     * "try again" replayed it.
     */
    private fun recover(player: ExoPlayer, error: androidx.media3.common.PlaybackException) {
        if (error.errorCode != androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS &&
            error.errorCode != androidx.media3.common.PlaybackException.ERROR_CODE_IO_UNSPECIFIED &&
            error.errorCode != androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
        ) return
        val id = player.currentMediaItem?.mediaId ?: return
        val stream = resolved.remove(id)?.first ?: return
        // A refused URL can be the sign-in gone stale; the next resolve checks it again
        com.lyrenne.android.auth.Session.markStale()
        val skip = refused[id].orEmpty()
        if (stream.client.isEmpty() || stream.client in skip) {
            // Already retried: start clean, so the user's own retry asks every client again
            refused.remove(id)
            return
        }
        refused[id] = skip + stream.client
        timber.log.Timber.i("Stream $id: player refused ${stream.client} (${error.errorCodeName}), trying the other clients")
        player.prepare()
        player.play()
    }

    override fun onDestroy() {
        com.lyrenne.android.audio.Eq.release()
        DeckPresenter.stop()
        GlyphShow.stop()
        com.lyrenne.android.surfaces.SystemSurfaces.stop(this)
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    companion object {
        const val PAUSE_AT_END = "lyrenne.pauseAtEnd"
        fun uriFor(videoId: String): Uri = Uri.parse("lyrenne://song/$videoId")
        fun videoIdOf(uri: Uri): String? =
            if (uri.scheme == "lyrenne" && uri.host == "song") uri.lastPathSegment else null
    }
}
