package com.lyrenne.android.lyrics

import com.lyrenne.desktop.lyrics.KoreanRomanizer

/**
 * A romanized reading under lyric lines in other scripts, the desktop's rules where Android can
 * follow them:
 * - Hangul through the desktop's own `KoreanRomanizer` (shared file, Revised Romanization with the
 *   common sound changes).
 * - Cyrillic through ICU's BGN/PCGN transform for the language the song's letters point to.
 * - Greek, Indic scripts, Chinese and the rest through ICU `Any-Latin`.
 * - Arabic, Hebrew, Thai and their neighbours get nothing: they leave vowels unwritten and a
 *   letter-by-letter spelling is unreadable.
 * - **Japanese**: kana lines are spelled out, but a line with kanji gets nothing. Reading kanji
 *   needs a dictionary (kuromoji, about 45 MB of heap on desktop), and ICU alone would give the
 *   Chinese reading, which is wrong rather than merely missing.
 *
 * ICU is Android's own (`android.icu`, API 29+), passed in as [transliterate] so the routing is
 * unit tested on the JVM. It returns null when a transform is missing.
 */
class Romanizer(private val transliterate: (id: String, text: String) -> String?) {

    /** The romanized form of every line that needs one, keyed by the line's text. Never throws. */
    fun romanize(lines: List<String>): Map<String, String> {
        val japanese = lines.any { line -> line.codePoints().anyMatch(::isKana) }
        val cyrillic by lazy { cyrillicFor(lines) }
        return lines.asSequence().filter(::needsRomanization).distinct().mapNotNull { line ->
            val out = runCatching {
                when {
                    japanese && line.codePoints().anyMatch(::isHan) -> null
                    japanese && line.codePoints().anyMatch(::isKana) -> transliterate("Katakana-Latin; Hiragana-Latin; NFC", japaneseParticles(line))
                    line.any(KoreanRomanizer::isHangulSyllable) -> KoreanRomanizer.romanize(line)
                    line.codePoints().anyMatch(::isCyrillic) -> bgn(cyrillic, line)
                    else -> transliterate("Any-Latin; NFC", line)
                }
            }.getOrNull()
            out?.let(::latinPunctuation)?.collapseSpaces()?.takeIf { it.isNotEmpty() && it != line }?.let { line to it }
        }.toMap()
    }

    private fun cyrillicFor(lines: List<String>): String {
        val all = lines.joinToString("\n").lowercase()
        return when {
            all.any { it in "іїєґ" } -> "Ukrainian-Latin/BGN"
            all.any { it == 'ў' } -> "Belarusian-Latin/BGN"
            all.any { it in "ђћџ" } -> "Serbian-Latin/BGN"
            all.any { it in "ѓќѕ" } -> "Macedonian-Latin/BGN"
            else -> "Russian-Latin/BGN"
        }
    }

    /** BGN word by word, a lone capital as "Ya" not "YA", without the prime marks. */
    private fun bgn(id: String, line: String): String? {
        var failed = false
        val out = line.replace(Regex("""\p{L}+""")) { m ->
            val word = m.value
            val latin = transliterate("$id; NFC", word) ?: transliterate("Cyrillic-Latin; NFC", word) ?: run { failed = true; word }
            if (word.length == 1 && word[0].isUpperCase()) latin.lowercase().replaceFirstChar { it.uppercaseChar() } else latin
        }.replace("ʹ", "").replace("ʺ", "")
        return if (failed) null else out
    }

    /** Lone particles written は, へ, を are said wa, e, o. Only whole space-separated words. */
    private fun japaneseParticles(line: String) =
        line.split(' ').joinToString(" ") { when (it) { "は" -> "わ"; "へ" -> "え"; "を" -> "お"; else -> it } }

    private fun latinPunctuation(s: String): String = buildString {
        for (c in s) append(PUNCTUATION[c] ?: c)
    }

    private fun String.collapseSpaces() =
        replace(Regex("""\s+"""), " ").replace(Regex(""" ([,.!?)])"""), "$1").replace("( ", "(").trim()

    companion object {
        private val PUNCTUATION = mapOf(
            '、' to ",", '。' to ".", '！' to "!", '？' to "?", '「' to "\"", '」' to "\"",
            '『' to "\"", '』' to "\"", '（' to "(", '）' to ")", '・' to " ", '〜' to "~", '～' to "~", '　' to " ",
        )

        fun needsRomanization(text: String): Boolean = text.codePoints().anyMatch(::isForeignLetter)

        private fun isForeignLetter(cp: Int): Boolean {
            if (!Character.isLetter(cp)) return false
            return when (Character.UnicodeScript.of(cp)) {
                Character.UnicodeScript.LATIN, Character.UnicodeScript.COMMON, Character.UnicodeScript.INHERITED,
                Character.UnicodeScript.ARABIC, Character.UnicodeScript.HEBREW, Character.UnicodeScript.THAI,
                Character.UnicodeScript.LAO, Character.UnicodeScript.KHMER, Character.UnicodeScript.MYANMAR,
                Character.UnicodeScript.SYRIAC, Character.UnicodeScript.THAANA -> false
                else -> true
            }
        }

        private fun isCyrillic(cp: Int) = Character.UnicodeScript.of(cp) == Character.UnicodeScript.CYRILLIC
        private fun isKana(cp: Int) = Character.UnicodeScript.of(cp).let { it == Character.UnicodeScript.HIRAGANA || it == Character.UnicodeScript.KATAKANA }
        private fun isHan(cp: Int) = Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN

        /** Android's own ICU, API 29+; below that only Korean, which needs no ICU, is read. */
        val system: Romanizer by lazy {
            val cache = HashMap<String, android.icu.text.Transliterator?>()
            Romanizer { id, text ->
                if (android.os.Build.VERSION.SDK_INT < 29) return@Romanizer null
                val t = synchronized(cache) {
                    cache.getOrPut(id) { runCatching { android.icu.text.Transliterator.getInstance(id) }.getOrNull() }
                } ?: return@Romanizer null
                synchronized(t) { t.transliterate(text) }
            }
        }
    }
}
