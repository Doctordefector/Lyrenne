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
            val response = YouTube.likeVideo(id, like)
            val ok = response.getOrNull()?.status?.value?.let { it in 200..299 } == true
            _lastError.value = if (ok) null else "YouTube did not take that ${if (like) "like" else "unlike"}. It is kept on this phone."
            if (!ok) Timber.w("Like $id=$like failed: ${response.exceptionOrNull()?.message ?: response.getOrNull()?.status}")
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
}
