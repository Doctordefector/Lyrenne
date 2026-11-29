package com.lyrenne.android.surfaces

import android.content.Context
import com.lyrenne.android.lyrics.LyricsRepository
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.settings.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The lyric surfaces outside Lyrenne's own screens: the Android 16 Live Update ([LiveLyrics]) and
 * status-bar lyrics on rooted phones ([StatusBarLyrics]). Started by PlaybackService, so they run
 * whenever music can play, and each follows its own setting, off by default.
 */
object SystemSurfaces {
    private var scope: CoroutineScope? = null

    /** Main thread. */
    fun start(context: Context) {
        if (scope != null) return
        val app = context.applicationContext
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = s
        PlayerHub.connect(app)
        // The lyrics view is what normally asks for lyrics. With the phone locked nothing is on
        // screen, so while either surface is on, the next song's lyrics are fetched from here
        s.launch {
            combine(
                Prefs.liveLyrics.flow,
                Prefs.statusBarLyrics.flow,
                PlayerHub.state.map { it.track }.distinctUntilChanged(),
            ) { live, bar, track -> if (live || bar) track else null }
                .collect { LyricsRepository.request(it) }
        }
        LiveLyrics.start(app, s)
        StatusBarLyrics.start(app, s)
    }

    fun stop(context: Context) {
        scope?.cancel()
        scope = null
        LiveLyrics.cancel(context.applicationContext)
    }
}
