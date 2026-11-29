package com.lyrenne.android.lyrics

import android.content.Context
import com.lyrenne.desktop.lyrics.LyricLine
import java.io.File

/**
 * Per-song lyrics timing, the desktop's `LyricsOffsets` rule: positive means the lyrics show
 * sooner (the sign LRC's `[offset:]` uses), zero is stored as no entry, capped at a minute either
 * way. The UI only ever says "earlier" and "later". Kept in `lyrics-offsets.txt`, one
 * `id<TAB>ms` per line.
 */
object LyricsOffsets {
    const val CAP_MS = 60_000L
    const val STEP_MS = 250L
    private var file: File? = null
    private val offsets = HashMap<String, Long>()

    fun init(context: Context) {
        val f = File(context.filesDir, "lyrics-offsets.txt")
        file = f
        runCatching {
            f.readLines().forEach { line ->
                val (id, ms) = line.split('\t').takeIf { it.size == 2 } ?: return@forEach
                ms.toLongOrNull()?.let { offsets[id] = it }
            }
        }
    }

    fun of(id: String): Long = synchronized(offsets) { offsets[id] ?: 0L }

    fun set(id: String, ms: Long) = synchronized(offsets) {
        val v = ms.coerceIn(-CAP_MS, CAP_MS)
        if (v == 0L) offsets.remove(id) else offsets[id] = v
        file?.let { f -> runCatching { f.writeText(offsets.entries.joinToString("\n") { "${it.key}\t${it.value}" }) } }
    }

    /** Lines moved by [offsetMs]: positive brings every line and word earlier. Plain lyrics stay. */
    fun shift(lines: List<LyricLine>, offsetMs: Long): List<LyricLine> =
        if (offsetMs == 0L) lines else lines.map { shiftLine(it, offsetMs) }

    private fun shiftLine(l: LyricLine, d: Long): LyricLine = if (l.timeMs < 0) l else l.copy(
        timeMs = (l.timeMs - d).coerceAtLeast(0),
        words = l.words?.map { w -> w.copy(startMs = (w.startMs - d).coerceAtLeast(0), endMs = (w.endMs - d).coerceAtLeast(0)) },
        background = l.background.map { shiftLine(it, d) },
    )

    /** "In time", "0.5 s earlier", "1.25 s later". */
    fun describe(offsetMs: Long): String = when {
        offsetMs == 0L -> "In time"
        else -> {
            val s = kotlin.math.abs(offsetMs) / 1000.0
            val text = if (s == s.toLong().toDouble()) "${s.toLong()}" else "%.2f".format(java.util.Locale.ROOT, s).trimEnd('0').trimEnd('.')
            "$text s ${if (offsetMs > 0) "earlier" else "later"}"
        }
    }
}
