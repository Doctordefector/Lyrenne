package com.lyrenne.android.playback

import com.metrolist.innertube.YouTube
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async

/**
 * Streams already found, and those being looked up (the desktop's `StreamUrls`, issue #37). A lookup
 * costs several round trips, which every skip used to pay. The next song's is made while the current
 * one plays, and two callers asking for one song share one lookup.
 */
internal class StreamUrls(
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val account: () -> String? = { YouTube.dataSyncId },
    private val find: suspend (videoId: String, skip: Set<String>) -> ResolvedStream?,
) {
    private data class Key(val videoId: String, val account: String?)

    private val streams = LinkedHashMap<Key, Deferred<ResolvedStream?>>()
    /** Per song, the clients whose URL the player was refused; the next lookup skips them. */
    private val refused = HashMap<String, Set<String>>()
    /** Songs the player was given a URL found earlier for, which may simply have gone stale. */
    private val servedKept = HashSet<String>()
    /** When a song's kept stream was last replaced for free: once a minute, or one that always fails would loop. */
    private val replacedAt = HashMap<String, Long>()

    /** The lookup for [videoId]: a stream still good, one on its way, or a new one. */
    @Synchronized
    fun lookup(videoId: String): Deferred<ResolvedStream?> {
        val key = Key(videoId, account())
        streams[key]?.takeIf { !it.isCompleted || isGood(it) }?.let { return it }
        val skip = refused[videoId].orEmpty()
        return scope.async { find(videoId, skip) }.also {
            streams.remove(key) // so it goes in as the newest
            streams[key] = it
            if (streams.size > MAX) streams.remove(streams.keys.first())
        }
    }

    /** [lookup] for the player, remembering whether it got one found earlier. */
    @Synchronized
    fun forPlayer(videoId: String): Deferred<ResolvedStream?> {
        if (streams[Key(videoId, account())]?.let(::isGood) == true) servedKept += videoId else servedKept -= videoId
        return lookup(videoId)
    }

    /**
     * The player could not open what it had for [videoId]. True when trying again is worth it: a kept
     * stream is replaced once without blaming its client; a fresh one's client is skipped, until the
     * same client comes back, which means every other had nothing.
     */
    @Synchronized
    fun refused(videoId: String): Boolean {
        val had = streams.entries.lastOrNull { it.key.videoId == videoId && it.value.isCompleted }?.value?.let(::streamOf)
        streams.keys.removeAll { it.videoId == videoId }
        if (servedKept.remove(videoId) && now() - (replacedAt[videoId] ?: -FREE_AGAIN_MS) >= FREE_AGAIN_MS) {
            replacedAt[videoId] = now()
            return true
        }
        had ?: return false
        val skip = refused[videoId].orEmpty()
        if (had.client.isEmpty() || had.client in skip) {
            // Start clean, so the listener's own retry asks every client again
            refused.remove(videoId)
            return false
        }
        refused[videoId] = skip + had.client
        return true
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun streamOf(lookup: Deferred<ResolvedStream?>): ResolvedStream? =
        if (!lookup.isCompleted || lookup.getCompletionExceptionOrNull() != null) null else lookup.getCompleted()

    /** A failed lookup is not kept, nor is a URL that does not say how long it lasts. */
    private fun isGood(lookup: Deferred<ResolvedStream?>): Boolean {
        val expires = streamOf(lookup)?.url?.let { EXPIRE.find(it) }?.groupValues?.get(1)?.toLongOrNull() ?: return false
        return expires * 1000 - now() > MARGIN_MS
    }

    private companion object {
        const val MAX = 50
        const val FREE_AGAIN_MS = 60_000L
        /** Long enough to play most songs through; one that outlasts it is recovered mid-song. */
        const val MARGIN_MS = 30 * 60_000L
        val EXPIRE = Regex("""[?&/]expire[=/](\d+)""")
    }
}
