package com.lyrenne.android.library

import android.content.Context
import com.metrolist.innertube.YouTube
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File

/**
 * Which songs are liked. The phone keeps its own copy so the heart is instant and works offline,
 * and every like or unlike the listener makes is pushed to YouTube when signed in, the desktop's
 * two-way rule (`YouTubeWrites`): the local copy stays the source of truth, a failed push is
 * reported in [lastError] and never rolled back, because silently undoing someone's tap is worse
 * than a stale remote. Only ever the listener's own taps reach YouTube: nothing here writes on its
 * own.
 *
 * The copy is filled from YouTube's Liked Music whenever that list loads ([learn]).
 */
object Likes {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var file: File? = null
    private val _liked = MutableStateFlow<Set<String>>(emptySet())
    val liked: StateFlow<Set<String>> = _liked.asStateFlow()
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    /** When each song's like was last changed here, so a list fetched before the tap cannot undo it. */
    private val editedAt = HashMap<String, Long>()
    // Pushes go one at a time and send the song's state at that moment, so a quick like-unlike
    // cannot land on YouTube in the wrong order
    private val pushLock = kotlinx.coroutines.sync.Mutex()
    private val pushed = HashMap<String, Boolean>()

    fun init(context: Context) {
        val f = File(context.filesDir, "likes.txt")
        file = f
        _liked.value = runCatching { f.readLines().filter { it.isNotBlank() }.toSet() }.getOrDefault(emptySet())
    }

    fun isLiked(id: String) = id in _liked.value

    fun toggle(id: String) = set(id, !isLiked(id))

    fun set(id: String, like: Boolean) {
        synchronized(this) {
            _liked.value = if (like) _liked.value + id else _liked.value - id
            editedAt[id] = System.currentTimeMillis()
            save()
        }
        if (YouTube.cookie == null) return
        scope.launch {
            pushLock.lock()
            try {
                val want = isLiked(id)
                if (pushed[id] == want) return@launch
                val response = YouTube.likeVideo(id, want)
                val ok = response.getOrNull()?.status?.value?.let { it in 200..299 } == true
                if (ok) pushed[id] = want
                else {
                    _lastError.value = "YouTube did not take that ${if (want) "like" else "unlike"}. It is kept on this phone."
                    Timber.w("Like $id=$want failed: ${response.exceptionOrNull()?.message ?: response.getOrNull()?.status}")
                }
            } finally {
                pushLock.unlock()
            }
        }
    }

    fun clearError() { _lastError.value = null }

    /**
     * Liked Music as YouTube has it, fetched from [fetchedAt]. A complete list replaces the local
     * copy (an unlike on another device clears the heart here too); a partial one only adds. Songs
     * changed here since the fetch began keep their local state either way.
     */
    fun syncFrom(ids: Collection<String>, fetchedAt: Long, complete: Boolean) = synchronized(this) {
        val merged = LikeRules.merge(_liked.value, ids, editedAt, fetchedAt, complete)
        if (merged == _liked.value) return
        _liked.value = merged
        ids.forEach { pushed[it] = true }
        save()
    }

    /** Reads the whole of Liked Music in the background, at most every 6 hours. */
    suspend fun refreshIfStale() {
        if (YouTube.cookie == null) return
        val now = System.currentTimeMillis()
        val last = com.lyrenne.android.settings.Prefs.likesSyncedAt.value.toLongOrNull() ?: 0L
        if (now - last < 6 * 3600_000L) return
        com.lyrenne.android.ui.Catalog.collection(com.lyrenne.android.ui.Catalog.likedMusic).onSuccess { p ->
            syncFrom(p.songs.map { it.id }, now, p.complete)
            if (p.complete) com.lyrenne.android.settings.Prefs.likesSyncedAt.set(now.toString())
        }
    }

    /**
     * Songs YouTube says are liked, from a Liked Music page fetched at [fetchedAt]. Added to the
     * local copy, except songs unliked here since that fetch began.
     */
    fun learn(ids: Collection<String>, fetchedAt: Long = System.currentTimeMillis()) = synchronized(this) {
        val add = LikeRules.learnable(ids, editedAt, fetchedAt)
        if (add.all { it in _liked.value }) return
        _liked.value = _liked.value + add
        save()
    }

    private fun save() {
        val f = file ?: return
        runCatching { f.writeText(_liked.value.joinToString("\n")) }
    }
}

/** Pure rules for [Likes], unit tested. */
object LikeRules {
    /** The ids from a remote list worth adding: those not edited here after [fetchedAt]. */
    fun learnable(ids: Collection<String>, editedAt: Map<String, Long>, fetchedAt: Long): List<String> =
        ids.filter { (editedAt[it] ?: Long.MIN_VALUE) < fetchedAt }

    /** See [Likes.syncFrom]. */
    fun merge(local: Set<String>, remote: Collection<String>, editedAt: Map<String, Long>, fetchedAt: Long, complete: Boolean): Set<String> {
        val editedSince = { id: String -> (editedAt[id] ?: Long.MIN_VALUE) >= fetchedAt }
        if (!complete) return local + learnable(remote, editedAt, fetchedAt)
        return remote.filterNot(editedSince).toSet() + local.filter(editedSince)
    }
}
