package com.lyrenne.android.lyrics

import com.lyrenne.android.playback.Track
import com.lyrenne.desktop.lyrics.LyricLine
import com.lyrenne.desktop.lyrics.LyricsParser
import com.metrolist.lrclib.LrcLib
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class LyricsState(val songId: String? = null, val lines: List<LyricLine>? = null, val loading: Boolean = false)

/**
 * Synced lyrics for the playing song, shared by every surface that shows them (phone, second
 * screen, Glyph Matrix). Parsed by the desktop's LyricsParser, so both apps read every format the
 * same way. LrcLib only for now; the desktop's five-provider chain comes over with LyricsManager.
 */
object LyricsRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(LyricsState())
    val state: StateFlow<LyricsState> = _state.asStateFlow()
    private var job: Job? = null

    fun request(track: Track?) {
        if (track == null || track.id == _state.value.songId) return
        job?.cancel()
        _state.value = LyricsState(track.id, null, loading = true)
        job = scope.launch {
            val raw = LrcLib.getLyrics(track.title, track.artist, (track.durationMs / 1000).toInt()).getOrNull()
            val lines = raw?.let { LyricsParser.parse(it) }
            if (_state.value.songId == track.id) _state.value = LyricsState(track.id, lines, loading = false)
        }
    }
}

/** Index of the line being sung at [positionMs], or -1 before the first. */
fun List<LyricLine>.lineAt(positionMs: Long): Int = indexOfLast { it.timeMs <= positionMs }
