package com.lyrenne.desktop.playback

import com.lyrenne.desktop.settings.PreferencesManager
import com.metrolist.innertube.YouTube
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async

/**
 * Stream URLs already found, and those being looked up. A lookup costs several round trips, which
 * every skip used to pay, going back to the last song included, and twice when two callers asked at
 * once (issue #37). Lookups run in [scope], so never on the UI thread a button press comes from,
 * and one caller giving up does not end it for the others.
 */
internal class StreamUrls(
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val find: suspend (videoId: String) -> String?,
) {
    /** A URL belongs to the quality it was picked for, and to the account and address that asked. */
    private data class Key(val videoId: String, val quality: Int, val account: String?, val proxy: Any?)

    private val urls = LinkedHashMap<Key, Deferred<String?>>()

    private fun key(videoId: String) =
        Key(videoId, PreferencesManager.preferences.value.audioQuality.bitrate, YouTube.dataSyncId, YouTube.proxy)

    /** The lookup for [videoId]: a URL still good, one in flight, or a new one. */
    @Synchronized
    fun lookup(videoId: String): Deferred<String?> {
        val key = key(videoId)
        urls[key]?.takeIf { !it.isCompleted || isGood(it) }?.let { return it }
        return scope.async { find(videoId) }.also { store(key, it) }
    }

    /** Whether [videoId] can start without waiting for the network. */
    @Synchronized
    fun isReady(videoId: String): Boolean = urls[key(videoId)]?.let(::isGood) == true

    /** Keeps a URL found some other way. */
    @Synchronized
    fun keep(videoId: String, url: String) = store(key(videoId), CompletableDeferred(url))

    /** VLC could not play what we had for [videoId]. */
    @Synchronized
    fun forget(videoId: String) {
        urls.keys.removeAll { it.videoId == videoId }
    }

    private fun store(key: Key, url: Deferred<String?>) {
        urls.remove(key) // so it goes in as the newest
        urls[key] = url
        if (urls.size > MAX) urls.remove(urls.keys.first())
    }

    /** A failed lookup is not kept, nor is a URL that does not say how long it lasts. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun isGood(lookup: Deferred<String?>): Boolean {
        if (!lookup.isCompleted || lookup.isCancelled) return false
        val expires = lookup.getCompleted()?.let { EXPIRE.find(it) }?.groupValues?.get(1)?.toLongOrNull() ?: return false
        return expires * 1000 - now() > MARGIN_MS
    }

    private companion object {
        const val MAX = 50
        /** Long enough to play most songs through; one that outlasts it is recovered mid-song. */
        const val MARGIN_MS = 30 * 60_000L
        val EXPIRE = Regex("""[?&/]expire[=/](\d+)""")
    }
}

/**
 * Which session to ask for a stream first. YouTube can refuse one account every stream while the
 * same network plays signed out. Asking the account first then cost each song a failed lookup, so
 * once two songs in a row went that way, signed out goes first for a while (issue #37). Only the
 * order changes: the account is still asked when signed out has nothing (uploads, Premium songs).
 */
internal class SessionOrder(private val now: () -> Long = System::currentTimeMillis) {
    private var account: String? = null
    private val refused = mutableSetOf<String>()
    private var until = 0L

    @Synchronized
    fun signedOutFirst(account: String?): Boolean = account == this.account && now() < until

    /** The account was asked first for [videoId]; [worked] is false when only signed out had it. */
    @Synchronized
    fun askedAccountFirst(account: String?, videoId: String, worked: Boolean) {
        if (worked || account != this.account) {
            this.account = account
            refused.clear()
            until = 0L
        }
        if (worked) return
        refused += videoId
        if (refused.size >= SONGS) until = now() + FOR_MS
    }

    private companion object {
        const val SONGS = 2
        const val FOR_MS = 10 * 60_000L
    }
}
