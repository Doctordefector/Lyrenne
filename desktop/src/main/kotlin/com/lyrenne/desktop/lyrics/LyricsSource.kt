package com.lyrenne.desktop.lyrics

// The Android app compiles this file too (sharedDesktopSources), so nothing of the desktop's here.

/** How well lyrics can follow the song, worst first. */
enum class LyricsQuality { PLAIN, LINES, WORDS }

/** What one source sent for a song. */
data class LyricsCandidate(val source: String, val text: String) {
    val lines: List<LyricLine>? by lazy { LyricsParser.parse(text) }
    val isSynced: Boolean get() = lines != null
    val hasWordTiming: Boolean get() = lines?.any { it.words != null } == true
    val quality: LyricsQuality
        get() = when {
            hasWordTiming -> LyricsQuality.WORDS
            isSynced -> LyricsQuality.LINES
            else -> LyricsQuality.PLAIN
        }

    /** The first couple of sung lines, for telling results apart in the picker. */
    val preview: String by lazy {
        (lines?.map { it.text } ?: text.lines())
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(2)
            .joinToString(" / ")
    }
}

/**
 * Where lyrics come from, in the order they are asked.
 *
 * [best] is the most a source can send, so the lookup knows when asking on is pointless.
 * [byId] sources are asked for the exact song. The others match on title and artist, and can
 * answer with a different one.
 */
enum class LyricsSource(
    val label: String,
    val best: LyricsQuality,
    val hint: String,
    val byId: Boolean = false,
) {
    BETTER_LYRICS("BetterLyrics", LyricsQuality.WORDS, "Word by word, for songs it already has"),
    LRCLIB("LrcLib", LyricsQuality.LINES, "Line by line, written by its community"),
    KUGOU("KuGou", LyricsQuality.LINES, "Line by line, strongest on Asian music"),
    YOUTUBE("YouTube", LyricsQuality.LINES, "YouTube Music's own lyrics", byId = true),
}

/**
 * Asks [sources] in order and returns the best timed answer, not merely the first: plain text from
 * one source used to stop the lookup before the next could offer the same lyrics in time (issue #39).
 *
 * Stops as soon as nothing left to ask could do better. [onFound] gets every improvement as it
 * arrives, so plain lyrics are on screen while a timed version is still being looked for.
 */
internal suspend fun findBestLyrics(
    sources: List<LyricsSource>,
    onFound: (LyricsCandidate) -> Unit = {},
    ask: suspend (LyricsSource) -> LyricsCandidate?,
): LyricsCandidate? {
    var best: LyricsCandidate? = null
    for (source in sources) {
        val current = best
        if (current != null && source.best <= current.quality) continue
        val found = ask(source)?.takeIf { it.text.isNotBlank() } ?: continue
        // Better timing is no improvement if it belongs to another song.
        val better = current == null ||
            (found.quality > current.quality && (source.byId || sameWords(current, found)))
        if (better) {
            best = found
            onFound(found)
        }
    }
    return best
}

// Combining marks are part of the word: Hindi and Bengali vowels are written with them.
private val WORD = Regex("""[\p{L}\p{M}\p{N}]+""")
private const val SAME_WORDS_SHARE = 0.5

/** True when two results are lyrics to the same song: most of the shorter one's words are in both. */
internal fun sameWords(a: LyricsCandidate, b: LyricsCandidate): Boolean {
    val first = a.vocabulary()
    val second = b.vocabulary()
    val smaller = minOf(first.size, second.size)
    return smaller > 0 && first.count { it in second } >= smaller * SAME_WORDS_SHARE
}

private fun LyricsCandidate.vocabulary(): Set<String> {
    val sung = lines?.joinToString("\n") { it.text } ?: text
    return WORD.findAll(sung.lowercase()).flatMap { match ->
        val word = match.value
        // Chinese and Japanese put no spaces between words, so they are compared by character.
        if (word.codePoints().anyMatch(::isUnspaced)) word.codePoints().toArray().map { String(Character.toChars(it)) }
        else listOf(word)
    }.toSet()
}

private fun isUnspaced(codePoint: Int): Boolean = when (Character.UnicodeScript.of(codePoint)) {
    Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> true
    else -> false
}
