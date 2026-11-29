package com.lyrenne.android.ui

/** One page of a long YouTube list and the token for the next, null at the end. */
data class ListPage<T>(val items: List<T>, val next: String?)

/**
 * Follows a YouTube list to its end. YouTube sends long lists (Liked Music, big playlists, library
 * tabs) a page at a time, about 100 songs or 25 tiles per page, and stopping after the first page
 * is what capped Liked Music at 100. Pure, so it is unit tested with fake pages.
 *
 * [onProgress] gets everything so far after each page, and whether more is coming, so a screen
 * can show the list as it grows. Stops at [maxPages], on a repeated token (a list that loops),
 * or when a page fails; [complete] in the result says which.
 */
object Paging {
    data class Result<T>(val items: List<T>, val complete: Boolean)

    suspend fun <T> all(
        first: ListPage<T>,
        maxPages: Int,
        fetch: suspend (String) -> ListPage<T>?,
        onProgress: (List<T>, Boolean) -> Unit = { _, _ -> },
    ): Result<T> {
        val items = first.items.toMutableList()
        var next = first.next
        val seen = HashSet<String>()
        var pages = 1
        onProgress(items.toList(), next != null)
        while (next != null) {
            if (pages >= maxPages || !seen.add(next)) {
                onProgress(items.toList(), false)
                return Result(items, complete = false)
            }
            val page = fetch(next)
            if (page == null) {
                onProgress(items.toList(), false)
                return Result(items, complete = false)
            }
            items += page.items
            next = page.next
            pages++
            onProgress(items.toList(), next != null)
        }
        return Result(items, complete = true)
    }
}
