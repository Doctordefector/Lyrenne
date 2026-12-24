package com.lyrenne.desktop.sync

import com.metrolist.innertube.YouTube
import com.lyrenne.desktop.auth.AuthManager
import com.lyrenne.desktop.db.DatabaseHelper
import com.lyrenne.desktop.download.DownloadManager
import com.lyrenne.desktop.playback.SongInfo
import com.lyrenne.desktop.settings.PreferencesManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * Pushes local library edits up to YouTube.
 *
 * Metrolist was read-only: adding a song to a playlist, liking a track, renaming or deleting a
 * playlist all wrote to the local database and stopped there, so nothing ever appeared on
 * YouTube. InnerTube has had the write endpoints all along — nothing called them.
 *
 * Writes are fire-and-forget so the UI stays instant and edits still work offline; the local DB
 * remains the source of truth for what you see. A failed push is surfaced through [lastError]
 * rather than rolled back, because silently undoing a user's edit is worse than a stale remote.
 */
object YouTubeWrites {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    fun clearError() { _lastError.value = null }

    private val isLoggedIn: Boolean get() = AuthManager.authState.value.isLoggedIn

    /**
     * Playlists created before this existed — or while signed out — carry an "LP" id and have
     * no counterpart on YouTube, so there is nothing to push them to.
     */
    fun isRemote(playlistId: String) = !playlistId.startsWith(LOCAL_PLAYLIST_PREFIX)

    const val LOCAL_PLAYLIST_PREFIX = "LP"

    private fun push(what: String, block: suspend () -> Result<*>) {
        if (!isLoggedIn) return
        scope.launch {
            runCatching { block() }
                .getOrElse { Result.failure<Unit>(it) }
                .onFailure {
                    Timber.w("YouTube $what failed: ${it.message}")
                    _lastError.value = "Couldn't $what on YouTube: ${it.message?.take(120)}"
                }
                .onSuccess { Timber.i("YouTube $what ok") }
        }
    }

    fun addToPlaylist(playlistId: String, videoId: String) {
        if (!isRemote(playlistId)) return
        push("add to playlist") { YouTube.addToPlaylist(playlistId, videoId) }
    }

    /**
     * Removal needs the playlist-item id (`setVideoId`), which is not the video id and is not
     * stored locally. It is resolved by reading the playlist back — one extra call, but it
     * avoids a schema migration purely to cache an id used only on delete.
     */
    fun removeFromPlaylist(playlistId: String, videoId: String) {
        if (!isRemote(playlistId)) return
        push("remove from playlist") {
            val page = YouTube.playlist(playlistId).getOrThrow()
            var setVideoId = page.songs.firstOrNull { it.id == videoId }?.setVideoId
            // Past the first 100 songs it is on a later page
            var cont = page.songsContinuation
            while (setVideoId == null && cont != null) {
                val next = YouTube.playlistContinuation(cont).getOrThrow()
                setVideoId = next.songs.firstOrNull { it.id == videoId }?.setVideoId
                cont = next.continuation
            }
            setVideoId ?: return@push Result.failure<Unit>(
                    IllegalStateException("song not found in remote playlist")
                )
            YouTube.removeFromPlaylist(playlistId, videoId, setVideoId)
        }
    }

    /**
     * When each song's like push last settled, [Long.MAX_VALUE] while one is in flight. A sync
     * whose snapshot was fetched before the push landed would otherwise undo the edit: re-like a
     * song just unliked here, or prune one just liked. See [likeEditedSince].
     */
    private val likeSettledAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** True if this song's like was changed here at or after [since], or is still being pushed. */
    fun likeEditedSince(videoId: String, since: Long) = (likeSettledAt[videoId] ?: 0L) >= since

    fun likeSong(videoId: String, liked: Boolean) {
        if (!isLoggedIn) return
        likeSettledAt[videoId] = Long.MAX_VALUE
        push(if (liked) "like song" else "unlike song") {
            try {
                YouTube.likeVideo(videoId, liked)
            } finally {
                likeSettledAt[videoId] = System.currentTimeMillis()
            }
        }
    }

    fun renamePlaylist(playlistId: String, name: String) {
        if (!isRemote(playlistId)) return
        push("rename playlist") { YouTube.renamePlaylist(playlistId, name) }
    }

    /** When a playlist was removed here. YouTube's listing can still carry it for a little while. */
    private val removedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** True for two minutes after [removePlaylist], so a sync does not bring the playlist straight back. */
    fun playlistRemovedRecently(id: String) =
        removedAt[id]?.let { System.currentTimeMillis() - it < 120_000 } == true

    /**
     * Delete a playlist, or take someone else's out of the library (see [playlistRemoval]).
     * YouTube goes first and the local row only goes once it agreed: the other way round, a refusal
     * looked like a delete until the next sync brought the playlist back.
     */
    fun removePlaylist(playlist: com.lyrenne.desktop.db.Playlist) {
        val removal = playlistRemoval(playlist.id, playlist.browseId, playlist.bookmarkedAt, playlist.isEditable != 0L) ?: return
        scope.launch {
            if (removal != PlaylistRemoval.LOCAL) {
                if (!isLoggedIn) {
                    _lastError.value = "Sign in to remove \"${playlist.name}\" from your YouTube account."
                    return@launch
                }
                val result = if (removal == PlaylistRemoval.DELETE_OWN) YouTube.deletePlaylist(playlist.id)
                    else YouTube.likePlaylist(playlist.id, false)
                val failure = result.exceptionOrNull()
                // 404: already gone on YouTube, which is what was asked for.
                val gone = (failure as? io.ktor.client.plugins.ClientRequestException)?.response?.status?.value == 404
                if (failure != null && !gone) {
                    Timber.w("Remove playlist failed ($removal): ${failure.message}")
                    _lastError.value = "YouTube didn't remove \"${playlist.name}\", so it is still here: ${failure.message?.take(120)}"
                    return@launch
                }
                removedAt[playlist.id] = System.currentTimeMillis()
            }
            DatabaseHelper.transaction {
                DatabaseHelper.clearPlaylistSongs(playlist.id)
                DatabaseHelper.deletePlaylist(playlist.id)
            }
            PlaylistCovers.sweepSoon()
            Timber.i("Remove playlist ok ($removal)")
        }
    }

    /**
     * Create a playlist, on YouTube when signed in so later edits can mirror, and insert it
     * locally either way. Returns the id to use locally.
     */
    suspend fun createPlaylist(requested: String): String {
        // YouTube refuses an empty title outright, and a nameless playlist is useless here too.
        val name = requested.trim().ifBlank { "New playlist" }
        if (isLoggedIn) {
            val remoteId = withContext(Dispatchers.IO) {
                runCatching { YouTube.createPlaylist(name) }
                    .onFailure {
                        Timber.w("YouTube create playlist failed: ${it.message}")
                        _lastError.value = refusalMessage("the new playlist", it) + " It was saved in Lyrenne; open it and press Put on YouTube to try again."
                    }
                    .getOrNull()
            }
            if (!remoteId.isNullOrBlank()) {
                DatabaseHelper.insertPlaylist(
                    id = remoteId,
                    name = name,
                    browseId = remoteId,
                    isEditable = true,
                    bookmarkedAt = java.time.LocalDateTime.now().toString()
                )
                return remoteId
            }
        }
        // Signed out, or YouTube refused: keep it local so the edit isn't lost.
        return DatabaseHelper.createLocalPlaylist(name)
    }

    /**
     * Plain words for YouTube refusing a write. A 400/403 on a fresh account is almost always
     * a Google account that has never been used on YouTube and so has no channel, which YouTube
     * requires before it lets anyone make a playlist; the message says how to fix that.
     */
    fun refusalMessage(what: String, e: Throwable?): String {
        val m = e?.message.orEmpty()
        return if ("400" in m || "403" in m || "INVALID_ARGUMENT" in m || "PERMISSION_DENIED" in m)
            "YouTube didn't accept $what. If this Google account has never been used on YouTube, " +
                "open music.youtube.com once and create a channel, then try again."
        else "Couldn't reach YouTube with $what: ${m.take(100)}"
    }

    data class PushResult(val remoteId: String, val total: Int, val refused: Int)

    /** A Put on YouTube in progress or just finished, by local playlist id. */
    data class PushState(val done: Int, val total: Int, val result: PushResult? = null, val error: String? = null) {
        val running get() = result == null && error == null
    }

    private val _pushes = MutableStateFlow<Map<String, PushState>>(emptyMap())
    val pushes: StateFlow<Map<String, PushState>> = _pushes.asStateFlow()

    /**
     * Starts [pushLocalPlaylist] in this object's own scope, not a screen's: leaving the playlist
     * page cancelled the screen-scoped version halfway (2.27.3), leaving YouTube with part of it.
     * A second press while one runs does nothing.
     */
    fun startPush(localId: String, total: Int) {
        if (_pushes.value[localId]?.running == true) return
        _pushes.value = _pushes.value + (localId to PushState(0, total))
        scope.launch {
            val r = pushLocalPlaylist(localId) { done, all -> _pushes.value = _pushes.value + (localId to PushState(done, all)) }
            _pushes.value = _pushes.value + (localId to r.fold(
                { PushState(it.total, it.total, result = it) },
                { PushState(0, total, error = it.message ?: "YouTube didn't accept it") }
            ))
        }
    }

    /**
     * Put a Lyrenne-only playlist (an "LP" id: made signed out, imported without the YouTube box,
     * or made while YouTube was refusing) on YouTube: create it there, add its songs one at a time
     * in order (concurrent adds land shuffled, and a burst does not look like a person), then swap
     * the local copy over to the YouTube id so later edits mirror. The local copy is only replaced
     * once YouTube has the playlist, so a failure leaves everything as it was.
     */
    suspend fun pushLocalPlaylist(localId: String, onProgress: (Int, Int) -> Unit = { _, _ -> }): Result<PushResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                check(isLoggedIn) { "Sign in to put playlists on YouTube" }
                require(!isRemote(localId)) { "This playlist is already on YouTube" }
                val playlist = DatabaseHelper.getPlaylistById(localId).first() ?: error("Playlist not found")
                val songs = DatabaseHelper.getSongsForPlaylist(localId).first()
                val remoteId = runCatching { YouTube.createPlaylist(playlist.name) }.getOrElse { e ->
                    Timber.w("Put on YouTube: create failed: ${e.message}")
                    _lastError.value = refusalMessage("the playlist", e)
                    throw IllegalStateException(refusalMessage("the playlist", e))
                }
                var refused = 0
                songs.forEachIndexed { i, song ->
                    val r = YouTube.addToPlaylist(remoteId, song.id)
                    // runCatching inside addToPlaylist also catches a cancellation; never count that
                    // as YouTube refusing a song, and never swap the local copy after one.
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    if (r.isFailure) {
                        if (refused == 0) Timber.w("Put on YouTube: a song was refused: ${r.exceptionOrNull()?.message?.take(200)}")
                        refused++
                    }
                    onProgress(i + 1, songs.size)
                    kotlinx.coroutines.delay(150)
                }
                val cover = PlaylistCovers.carryOver(localId, remoteId)
                DatabaseHelper.transaction {
                    DatabaseHelper.insertPlaylist(
                        id = remoteId, name = playlist.name, browseId = remoteId, isEditable = true,
                        bookmarkedAt = java.time.LocalDateTime.now().toString(), thumbnailUrl = cover
                    )
                    songs.forEachIndexed { i, song -> DatabaseHelper.addSongToPlaylist(remoteId, song.id, i) }
                    DatabaseHelper.clearPlaylistSongs(localId)
                    DatabaseHelper.deletePlaylist(localId)
                }
                PlaylistCovers.sweepSoon()
                Timber.i("Put on YouTube: \"${playlist.name}\" is $remoteId, ${songs.size} songs, $refused refused")
                PushResult(remoteId, songs.size, refused)
            }
        }
}

/** What removing a playlist does. */
enum class PlaylistRemoval {
    /** Only a row in Lyrenne: made here, or no longer in the YouTube library. */
    LOCAL,
    /** The user's own YouTube playlist: deleted there too. */
    DELETE_OWN,
    /** Someone else's playlist saved to the library: unsaved, never deleted. */
    REMOVE_SAVED,
}

/** Null for the playlists YouTube makes itself (Liked Music, Episodes for Later, Sounds from Shorts). */
fun playlistRemoval(id: String, browseId: String?, bookmarkedAt: String?, isEditable: Boolean): PlaylistRemoval? = when {
    id.removePrefix("VL") in setOf("LM", "SE", "SS") -> null
    browseId == null || bookmarkedAt == null -> PlaylistRemoval.LOCAL
    isEditable -> PlaylistRemoval.DELETE_OWN
    else -> PlaylistRemoval.REMOVE_SAVED
}

/** Like or unlike locally and on YouTube. The song may not be in the library yet, so add it first. */
fun setLiked(song: SongInfo, liked: Boolean, downloaded: Boolean) {
    DatabaseHelper.insertSong(
        id = song.id,
        title = song.title,
        duration = song.duration,
        thumbnailUrl = song.thumbnailUrl,
        albumName = song.album
    )
    DatabaseHelper.updateSongLiked(song.id, liked)
    YouTubeWrites.likeSong(song.id, liked)
    if (liked && !downloaded && PreferencesManager.preferences.value.autoDownloadOnLike) {
        DownloadManager.queueDownload(song)
    }
}
