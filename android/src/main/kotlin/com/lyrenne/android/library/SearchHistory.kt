package com.lyrenne.android.library

import com.lyrenne.android.settings.Prefs

/** Recent searches, newest first, kept in [Prefs.searchHistory]. Off while history is paused. */
object SearchHistory {
    const val MAX = 20

    fun list(): List<String> = decode(Prefs.searchHistory.value)

    fun record(query: String) {
        if (Prefs.pauseSearchHistory.value) return
        Prefs.searchHistory.set(encode(add(list(), query)))
    }

    fun remove(query: String) = Prefs.searchHistory.set(encode(list().filter { it != query }))

    fun clear() = Prefs.searchHistory.set("")

    /** [query] at the front, once (case-insensitively), the list capped at [MAX]. */
    fun add(history: List<String>, query: String): List<String> {
        val q = query.trim().replace('\n', ' ')
        if (q.isEmpty()) return history
        return (listOf(q) + history.filter { !it.equals(q, ignoreCase = true) }).take(MAX)
    }

    fun decode(text: String): List<String> = text.split('\n').filter { it.isNotBlank() }
    fun encode(list: List<String>): String = list.joinToString("\n")
}
