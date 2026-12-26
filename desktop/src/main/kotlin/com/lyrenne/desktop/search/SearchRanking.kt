package com.lyrenne.desktop.search

import java.text.Normalizer

/**
 * Keeps edits of a song (slowed, remix, karaoke...) below the song itself in search (issue #38).
 *
 * YouTube's order is trusted for everything else: nothing that is not an edit ever moves past
 * anything else that is not one, and edits only move when an original that fits the search is further
 * down. So a misspelt search, which fits nothing by its words, keeps YouTube's order untouched.
 *
 * No desktop imports: the Android app compiles this file too.
 */
object SearchRanking {
    /** Edits by any reading, wherever the word stands. */
    private val anywhere = listOf(
        Regex("""\bslowed\b""") to "slowed", Regex("""\breverb\b""") to "reverb",
        Regex("""\bsped ?up\b""") to "sped", Regex("""\bspeed ?up\b""") to "speed", Regex("""\bnightcore\b""") to "nightcore",
        Regex("""\b8d\b""") to "8d", Regex("""\bbass ?boosted\b""") to "bass", Regex("""\bkaraoke\b""") to "karaoke",
        Regex("""\bmade famous by\b|\bin the style of\b|\boriginally performed by\b|\bbacking track\b""") to "karaoke",
        Regex("""\bcover(ed)? by\b|\bcover version\b""") to "cover",
    )
    /** Words real titles use too ("Cover Me Up"), so in a title they count only in brackets or after a dash. */
    private val aside = listOf(
        Regex("""\bremix(ed)?\b|\brmx\b""") to "remix", Regex("""\bcover\b""") to "cover", Regex("""\binstrumental\b""") to "instrumental",
    )
    private val asideText = Regex("""[(\[]([^)\]]*)[)\]]|\s[-–—]\s(.*)$""")

    /** Search results: [title] says what an item is called, [words] everything a search may name it by. */
    fun <T> results(query: String, items: List<T>, title: (T) -> String, words: (T) -> String): List<T> =
        originalsFirst(query, items, words) { isEdit(query, title(it)) }

    /** What YouTube would complete a half-typed search to. */
    fun suggestions(query: String, list: List<String>): List<String> =
        originalsFirst(query, list, { it }) { isEdit(query, it, plainText = true) }

    /** Whether [title] is an edit the search did not ask for. [plainText]: no brackets to go by. */
    internal fun isEdit(query: String, title: String, plainText: Boolean = false): Boolean {
        val t = fold(title)
        val asked = tokens(query)
        val around = if (plainText) t else asideText.findAll(t).joinToString(" ") { it.value }
        // The start of the word is enough: "slow" is on its way to "slowed"
        fun wanted(word: String) = asked.any { it.startsWith(word) } || asked.lastOrNull()?.let { word.startsWith(it) } == true
        return anywhere.any { (r, word) -> r.containsMatchIn(t) && !wanted(word) } ||
            aside.any { (r, word) -> r.containsMatchIn(around) && !wanted(word) }
    }

    private fun <T> originalsFirst(query: String, items: List<T>, words: (T) -> String, edit: (T) -> Boolean): List<T> {
        val asked = tokens(query)
        if (asked.isEmpty()) return items
        val edits = items.map(edit)
        val last = items.indices.lastOrNull { i -> !edits[i] && tokens(words(items[i])).let { have -> asked.all { a -> have.any { it.startsWith(a) } } } } ?: return items
        val (moved, kept) = (0..last).partition { edits[it] }
        return (kept + moved + (last + 1..items.lastIndex)).map(items::get)
    }

    private fun tokens(s: String) = Regex("""[\p{L}\p{N}]+""").findAll(fold(s)).map { it.value }.toList()

    /** Lower case, no accents, and "don't" is one word. */
    private fun fold(s: String) =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("""\p{Mn}|['’]"""), "").lowercase()
}
