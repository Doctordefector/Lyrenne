package com.lyrenne.android.glyph

import com.lyrenne.desktop.lyrics.LyricLine

/**
 * What the synced lyrics say about the voice right now, for the words Glyph light. The lyrics
 * already know when the words are said (and Lyrenne applies the per-song timing to them), which
 * beats any guess from the audio in a dense mix, where synths and backing parts fill the same
 * frequencies a voice does.
 */
sealed interface LyricHint {
    /** No synced lyrics for this song (or still loading): the audio alone decides. */
    data object Unknown : LyricHint
    /** Between lines: nobody is singing, the vocal zone stays dark. */
    data object Instrumental : LyricHint
    /**
     * Inside a sung line. [wordStart]: a word (or the line itself) began since the last frame.
     * [inWord]: with word-timed lyrics, whether a word is being sung right now; null when the
     * lyrics only time whole lines, and the audio finds the syllables within the line.
     */
    data class Singing(val wordStart: Boolean, val inWord: Boolean?) : LyricHint
}

object LyricCues {
    /** A line with no next line to end it is taken to last at most this long. */
    const val MAX_LINE_MS = 8_000L
    /**
     * Lead-in: a line counts as sung from a moment before its stamp. Measured 2026-12 on nine
     * songs against the vocal stem's own onsets: LrcLib line stamps sit a median 0 to 90 ms after
     * the singing starts (63 to 88% within 150 ms), so the lead is small.
     */
    const val LEAD_MS = 60L

    /**
     * The hint at [positionMs], with [previousMs] the position at the last frame (for "a word
     * began since"). Lines that are blank or only a music note are instrumental breaks.
     */
    fun hint(lines: List<LyricLine>, positionMs: Long, previousMs: Long): LyricHint {
        if (lines.isEmpty() || lines.first().timeMs < 0) return LyricHint.Unknown
        val pos = positionMs + LEAD_MS
        val prev = previousMs + LEAD_MS
        val i = lines.indexOfLast { it.timeMs <= pos }
        if (i < 0) return LyricHint.Instrumental
        val line = lines[i]
        if (!isSung(line)) return LyricHint.Instrumental
        val end = lineEnd(lines, i)
        if (pos >= end) return LyricHint.Instrumental
        val lineStarted = line.timeMs in (prev + 1)..pos
        val words = line.words?.takeIf { it.isNotEmpty() }
        if (words == null) return LyricHint.Singing(wordStart = lineStarted, inWord = null)
        val wordStarted = words.any { it.startMs in (prev + 1)..pos }
        val inWord = words.any { pos >= it.startMs && pos < it.endMs }
        return LyricHint.Singing(wordStart = lineStarted || wordStarted, inWord = inWord)
    }

    private fun isSung(line: LyricLine) = line.text.any { it.isLetterOrDigit() }

    /** Where a line stops: its last word's end when timed, else the next line, capped. */
    fun lineEnd(lines: List<LyricLine>, i: Int): Long {
        val line = lines[i]
        line.words?.lastOrNull()?.let { return it.endMs }
        val next = lines.getOrNull(i + 1)?.timeMs ?: Long.MAX_VALUE
        return minOf(next, line.timeMs + MAX_LINE_MS)
    }
}
