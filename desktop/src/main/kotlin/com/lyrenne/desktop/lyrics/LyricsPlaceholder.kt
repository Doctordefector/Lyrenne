package com.lyrenne.desktop.lyrics

/**
 * Lyrics a provider sends for a song with no words: KuGou's "纯音乐，请欣赏" ("instrumental,
 * please enjoy") and its longer forms. Shown as lyrics they read as a wrong match, so they count
 * as no lyrics at all and the chain moves on. Same rule as the Android app's LyricsPlaceholder.
 */
object LyricsPlaceholder {
    private val NOTICES = listOf("纯音乐", "請欣賞", "请欣赏", "没有填词", "沒有填詞")

    // KuGou sometimes puts "作词 : x" / "作曲 : x" credits around the notice
    private val CREDIT = Regex("""^(作词|作曲|词|曲|编曲)\s*[:：]""")

    /** True when every non-blank line is such a notice (or a credit line around one). */
    fun isNotice(lines: List<String>): Boolean {
        val words = lines.map { it.trim() }.filter { it.isNotEmpty() && it != "♪" }
        if (words.isEmpty() || words.size > 3) return false
        return words.any { w -> NOTICES.any { it in w } } &&
            words.all { w -> NOTICES.any { it in w } || CREDIT.containsMatchIn(w) }
    }

    /** [isNotice] for raw provider text: its timed lines when it has any, else its plain lines. */
    fun isNotice(text: String): Boolean =
        isNotice(LyricsParser.parse(text)?.map { it.text } ?: text.lines())
}
