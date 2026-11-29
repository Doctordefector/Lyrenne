package com.lyrenne.android.surfaces

import android.content.Context
import com.lyrenne.android.R
import com.lyrenne.android.lyrics.LyricsRepository
import com.lyrenne.android.lyrics.LyricsState
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.playback.Track
import com.lyrenne.android.settings.Prefs
import com.lyrenne.desktop.lyrics.LyricLine
import io.github.proify.lyricon.lyric.model.LyricWord
import io.github.proify.lyricon.lyric.model.RichLyricLine
import io.github.proify.lyricon.lyric.model.Song
import io.github.proify.lyricon.provider.LyriconFactory
import io.github.proify.lyricon.provider.ProviderLogo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Status-bar lyrics on rooted phones, through Lyricon's provider SDK (Apache-2.0). Lyricon is an
 * LSPosed module that draws lyrics in SystemUI; a player hands it the whole song once (lines with
 * word timing, backing vocals as the secondary line) and then only its play state and position, and
 * Lyricon highlights along by itself. Where the module is not installed the registration broadcast
 * reaches nobody and nothing else happens.
 *
 * Opt-in ([Prefs.statusBarLyrics]). Turning it off unregisters and destroys the provider.
 */
object StatusBarLyrics {
    /** Position goes into shared memory (no binder call), so a smooth rate costs next to nothing. */
    private const val POSITION_MS = 50L

    fun start(context: Context, scope: CoroutineScope) {
        scope.launch {
            Prefs.statusBarLyrics.flow.collectLatest { on ->
                if (on) runCatching { publish(context) }.onFailure { Timber.w("Lyricon: ${it.message}") }
            }
        }
    }

    private suspend fun publish(context: Context) {
        val logo = runCatching { ProviderLogo.fromDrawable(context, R.drawable.ic_stat_lyrenne) }.getOrNull()
        val provider = LyriconFactory.createProvider(context, logo = logo)
        provider.register()
        val player = provider.player
        try {
            coroutineScope {
                launch {
                    combine(PlayerHub.state.map { it.track }.distinctUntilChanged(), LyricsRepository.state) { track, lyrics ->
                        songFor(track, lyrics)
                    }.distinctUntilChanged().collect { player.setSong(it) }
                }
                launch {
                    PlayerHub.state.distinctUntilChangedBy { it.isPlaying }.collect { player.setPlaybackState(it.isPlaying) }
                }
                launch {
                    // PlayerHub reports every 200 ms; between reports the position is carried on
                    var reported = PlayerHub.state.value
                    var reportedAt = System.currentTimeMillis()
                    while (true) {
                        val now = PlayerHub.state.value
                        val at = System.currentTimeMillis()
                        if (now !== reported) {
                            reported = now
                            reportedAt = at
                        }
                        player.setPosition(extrapolate(reported, reportedAt, at))
                        delay(if (reported.isPlaying) POSITION_MS else 500)
                    }
                }
            }
        } finally {
            provider.unregister()
            provider.destroy()
        }
    }

    /** The song as Lyricon wants it, or null when nothing is loaded. */
    fun songFor(track: Track?, lyrics: LyricsState): Song? {
        track ?: return null
        val lines = lyrics.lines.takeIf { lyrics.songId == track.id }
        return Song(
            id = track.id,
            name = track.title,
            artist = track.artist,
            duration = track.durationMs,
            lyrics = lines?.let { toLyricon(it, track.durationMs) },
        )
    }

    /**
     * Lyrenne's lines as Lyricon's. A line ends where the next begins (blank lines included, so an
     * instrumental gap shows nothing), or at its last word, or 5 s on, never past the song's end.
     * Blank lines themselves are dropped: Lyricon discards a line without text anyway.
     */
    fun toLyricon(lines: List<LyricLine>, durationMs: Long): List<RichLyricLine> =
        lines.mapIndexedNotNull { i, line ->
            if (line.text.isBlank()) return@mapIndexedNotNull null
            val next = lines.getOrNull(i + 1)?.timeMs?.takeIf { it > line.timeMs }
            val lastWord = line.words?.maxOfOrNull { it.endMs }?.takeIf { it > line.timeMs }
            var end = next ?: lastWord ?: (line.timeMs + 5_000)
            if (durationMs > line.timeMs) end = minOf(end, durationMs)
            val backing = line.background.filter { it.text.isNotBlank() }
            RichLyricLine(
                begin = line.timeMs,
                end = end,
                text = line.text,
                words = line.words?.map { LyricWord(begin = it.startMs, end = it.endMs, text = it.text) },
                secondary = backing.takeIf { it.isNotEmpty() }?.joinToString(" ") { it.text.trim() },
                secondaryWords = backing.flatMap { b -> b.words.orEmpty() }
                    .map { LyricWord(begin = it.startMs, end = it.endMs, text = it.text) }
                    .takeIf { it.isNotEmpty() },
            )
        }

    /** Where playback is at [atMs], given the report [now] taken at [reportedAtMs]. */
    fun extrapolate(now: NowPlaying, reportedAtMs: Long, atMs: Long): Long {
        if (!now.isPlaying) return now.positionMs
        val p = now.positionMs + (atMs - reportedAtMs).coerceIn(0, 1_000)
        return if (now.durationMs > 0) minOf(p, now.durationMs) else p
    }
}
