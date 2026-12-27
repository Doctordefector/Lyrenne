package com.lyrenne.android.lyrics

import android.content.Context
import com.lyrenne.android.playback.Track
import com.lyrenne.android.settings.Prefs
import com.lyrenne.desktop.lyrics.LyricLine
import com.lyrenne.desktop.lyrics.LyricsCache
import com.lyrenne.desktop.lyrics.LyricsCandidate
import com.lyrenne.desktop.lyrics.LyricsSource
import com.lyrenne.desktop.lyrics.findBestLyrics
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.WatchEndpoint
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
import java.io.File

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
 * Glyph Matrix, Live Update). The sources, how their answers are compared and the kept copies are
 * the desktop's own code (LyricsSource, LyricsCache, LyricsParser), so both apps show the same.
 */
object LyricsRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(LyricsState())
    val state: StateFlow<LyricsState> = _state.asStateFlow()
    private var job: Job? = null

    fun init(context: Context) {
        LyricsCache.open(File(context.cacheDir, "lyrics"))
        scope.launch { LyricsCache.prune() }
    }

    /** The sources switched on in Settings, in the order they are asked. */
    fun sourcesOn(off: String = Prefs.lyricsSourcesOff.value): List<LyricsSource> {
        val names = off.split(',')
        return LyricsSource.entries.filter { it.name !in names }
    }

    fun setSource(source: LyricsSource, on: Boolean) {
        val off = LyricsSource.entries - sourcesOn().toSet()
        Prefs.lyricsSourcesOff.set((if (on) off - source else off + source).joinToString(",") { it.name })
    }

    fun request(track: Track?) {
        if (track == null || track.id == _state.value.songId) return
        lookUp(track)
    }

    /** Looks [track]'s lyrics up afresh, past the kept copy. */
    fun lookUpAgain(track: Track) {
        LyricsCache.remove(track.id)
        lookUp(track)
    }

    private fun lookUp(track: Track) {
        job?.cancel()
        raw = null
        _state.value = LyricsState(track.id, null, loading = true)
        job = scope.launch {
            val sources = sourcesOn()
            LyricsCache.get(track.id)?.takeIf { kept -> sources.any { it.label == kept.source } }?.let { kept ->
                ensureActive()
                publish(track.id, kept.toState(track.id))
                return@launch
            }
            // -1 asks for any length; 0 would match no recording at all
            val seconds = (track.durationMs / 1000).toInt().takeIf { it > 0 } ?: -1
            val best = findBestLyrics(
                sources,
                onFound = {
                    ensureActive()
                    Timber.i("Lyrics for ${track.id} from ${it.source}: ${it.quality}")
                    publish(track.id, it.toState(track.id))
                },
            ) { source ->
                val text = ask(source, track, seconds)
                // The providers wrap their work in runCatching, which swallows the cancellation a
                // song change delivers; without this a stale lookup runs on down the chain
                ensureActive()
                text?.let { LyricsCandidate(source.label, it) }?.takeUnless { answer ->
                    // KuGou answers an instrumental with a one-line notice in Chinese, which then sat
                    // on screen as the song's lyrics. Not lyrics: try the next source
                    LyricsPlaceholder.isNotice(answer.lines?.map { it.text } ?: answer.text.lines())
                }
            }
            ensureActive()
            when {
                best == null -> publish(track.id, LyricsState(track.id, null, loading = false))
                // Without a length the match is a guess, too loose to keep
                seconds > 0 -> LyricsCache.put(track.id, best)
            }
        }
    }

    private suspend fun ask(source: LyricsSource, track: Track, seconds: Int): String? = when (source) {
        LyricsSource.BETTER_LYRICS -> BetterLyrics.getLyrics(track.title, track.artist, seconds).getOrNull()
        LyricsSource.LRCLIB -> LrcLib.getLyrics(track.title, track.artist, seconds).getOrNull()
        LyricsSource.KUGOU -> KuGou.getLyrics(track.title, track.artist, seconds).getOrNull()
        LyricsSource.YOUTUBE -> YouTube.next(WatchEndpoint(videoId = track.id)).getOrNull()?.lyricsEndpoint?.let { page ->
            YouTube.timedLyrics(page).getOrNull()?.takeIf { it.isNotBlank() } ?: YouTube.lyrics(page).getOrNull()
        }
    }

    private fun LyricsCandidate.toState(id: String): LyricsState =
        lines?.let { LyricsState(id, it, synced = true, source = source) }
            ?: LyricsState(id, plainLines(text), synced = false, source = source)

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
