package com.lyrenne.android.lyrics

import com.lyrenne.android.playback.Track
import com.lyrenne.desktop.lyrics.LyricLine
import com.lyrenne.desktop.lyrics.LyricsParser
import com.metrolist.kugou.KuGou
import com.metrolist.lrclib.LrcLib
import com.metrolist.music.betterlyrics.BetterLyrics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * [synced] false means [lines] are plain lyrics with no timing: shown as static text, nothing
 * highlighted or followed. Every line then has timeMs -1.
 */
data class LyricsState(
    val songId: String? = null,
    val lines: List<LyricLine>? = null,
    val loading: Boolean = false,
    val synced: Boolean = true,
    val source: String? = null,
    /** This song's timing nudge ([LyricsOffsets]), already applied to [lines]. */
    val offsetMs: Long = 0,
    /** Romanized readings by line text, for lines in other scripts ([Romanizer]). */
    val romanized: Map<String, String> = emptyMap(),
)

/**
 * Lyrics for the playing song, shared by every surface that shows them (phone, second screen,
 * Glyph Matrix, Live Update). Parsed by the desktop's LyricsParser, so both apps read every format
 * the same way. Same order as the desktop chain: BetterLyrics (word timing), LrcLib, KuGou; the
 * first synced result wins, and plain lyrics from any of them are kept as a last resort.
 */
object LyricsRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(LyricsState())
    val state: StateFlow<LyricsState> = _state.asStateFlow()
    private var job: Job? = null

    private val providers: List<Pair<String, suspend (String, String, Int) -> Result<String>>> = listOf(
        "BetterLyrics" to { t, a, d -> BetterLyrics.getLyrics(t, a, d) },
        "LrcLib" to { t, a, d -> LrcLib.getLyrics(t, a, d) },
        "KuGou" to { t, a, d -> KuGou.getLyrics(t, a, d) },
    )

    fun request(track: Track?) {
        if (track == null || track.id == _state.value.songId) return
        job?.cancel()
        raw = null
        _state.value = LyricsState(track.id, null, loading = true)
        job = scope.launch {
            val seconds = (track.durationMs / 1000).toInt()
            var plain: Pair<String, String>? = null
            for ((name, fetch) in providers) {
                val raw = fetch(track.title, track.artist, seconds).getOrNull()?.takeIf { it.isNotBlank() }
                // The providers wrap their work in runCatching, which swallows the cancellation a
                // song change delivers; without this a stale lookup runs on down the chain
                ensureActive()
                if (raw == null) continue
                val lines = LyricsParser.parse(raw)
                // KuGou answers an instrumental with a one-line notice in Chinese, which then sat
                // on screen as the song's lyrics. Not lyrics: try the next provider
                if (lines != null && LyricsPlaceholder.isNotice(lines.map { it.text })) { Timber.i("Lyrics for ${track.id}: $name sent an instrumental notice"); continue }
                if (!lines.isNullOrEmpty()) {
                    Timber.i("Lyrics for ${track.id} from $name")
                    publish(track.id, LyricsState(track.id, lines, loading = false, synced = true, source = name))
                    return@launch
                }
                if (plain == null) plain = name to raw
            }
            val fallback = plain?.let { (name, raw) ->
                LyricsState(track.id, plainLines(raw), loading = false, synced = false, source = name)
            } ?: LyricsState(track.id, null, loading = false)
            publish(track.id, fallback)
        }
    }

    // The lines as the provider timed them; [state] carries them moved by the song's offset, so
    // every surface (player, deck, Live Update, status bar) follows a nudge without knowing of it
    private var raw: List<LyricLine>? = null

    private fun publish(id: String, s: LyricsState) {
        if (_state.value.songId != id) return
        raw = s.lines
        val offset = if (s.synced) LyricsOffsets.of(id) else 0L
        // Worked out once for the whole song, off the main thread (publish runs in the lookup)
        val romanized = s.lines?.let { lines -> Romanizer.system.romanize(lines.flatMap { l -> listOf(l.text) + l.background.map { it.text } }) }.orEmpty()
        _state.value = s.copy(lines = s.lines?.let { LyricsOffsets.shift(it, offset) }, offsetMs = offset, romanized = romanized)
    }

    /** Moves the current song's lyrics by [deltaMs] (positive: sooner) and keeps it for next time. */
    fun nudge(deltaMs: Long) = setOffset(_state.value.offsetMs + deltaMs)

    fun setOffset(ms: Long) {
        val s = _state.value
        val id = s.songId ?: return
        if (!s.synced || s.loading || raw == null) return
        LyricsOffsets.set(id, ms)
        val offset = LyricsOffsets.of(id)
        _state.value = s.copy(lines = raw?.let { LyricsOffsets.shift(it, offset) }, offsetMs = offset)
    }

    /** Plain text as untimed lines, LRC tags and blank runs dropped. */
    fun plainLines(raw: String): List<LyricLine> =
        raw.lines().map { it.replace(Regex("""^\[[^\]]*\]"""), "").trim() }
            .filter { it.isNotEmpty() }
            .map { LyricLine(-1, it) }
}

/** Index of the line being sung at [positionMs], or -1 before the first (and for plain lyrics). */
fun List<LyricLine>.lineAt(positionMs: Long): Int =
    if (firstOrNull()?.timeMs == -1L) -1 else indexOfLast { it.timeMs <= positionMs }
