package com.lyrenne.desktop.sync

import com.lyrenne.desktop.AppPaths
import com.lyrenne.desktop.auth.AuthManager
import com.lyrenne.desktop.db.DatabaseHelper
import com.lyrenne.desktop.db.Playlist
import com.metrolist.innertube.YouTube
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * A playlist's own cover picture.
 *
 * On a YouTube playlist the picture goes to YouTube first and the row changes only once YouTube
 * took it: every sync writes YouTube's cover over the row, so one kept only here would vanish. A
 * cover changed on the phone arrives through that same sync.
 *
 * A Lyrenne-only playlist keeps its picture in `data/playlist-covers`, and the row holds
 * `cover:<file name>` rather than a path, because a portable copy's folder moves. Put on YouTube
 * takes the picture along.
 */
object PlaylistCovers {
    private const val LOCAL = "cover:"
    private val FILE_NAME = Regex("""^[\w-]+\.jpg$""")

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val mutex = Mutex()

    val dir: File get() = File(AppPaths.dataDir, "playlist-covers")

    fun isCoverFile(name: String) = FILE_NAME.matches(name)

    /** What to hand Coil for a playlist's stored thumbnail. */
    fun art(stored: String?): Any? =
        if (stored?.startsWith(LOCAL) == true) localFile(stored)?.takeIf { it.exists() } else stored

    /** The stored thumbnail for clients outside this process, which cannot read a file here. */
    fun webUrl(stored: String?): String? = stored?.takeUnless { it.startsWith(LOCAL) }

    /** True for a picture someone chose, not one made from the songs. YouTube names its own copies so. */
    fun isCustom(stored: String?) = stored != null && (stored.startsWith(LOCAL) || "studio_square_thumbnail" in stored)

    /** The user's own playlists, here or on YouTube. Not someone else's, nor the ones YouTube makes. */
    fun canEdit(playlist: Playlist): Boolean = when (target(playlist)) {
        PlaylistRemoval.DELETE_OWN -> true
        PlaylistRemoval.LOCAL -> playlist.browseId == null
        else -> false
    }

    private fun target(p: Playlist) = playlistRemoval(p.id, p.browseId, p.bookmarkedAt, p.isEditable != 0L)

    private fun localFile(stored: String): File? =
        stored.removePrefix(LOCAL).takeIf(::isCoverFile)?.let { File(dir, it) }

    /** A change on its way to YouTube, or why the last one failed. */
    data class Status(val busy: Boolean, val error: String? = null)

    private val _status = MutableStateFlow<Map<String, Status>>(emptyMap())
    val status: StateFlow<Map<String, Status>> = _status.asStateFlow()

    private val changedAt = ConcurrentHashMap<String, Long>()

    /** True once the cover was changed here this session: the row is then newer than an open page. */
    fun changedHere(id: String) = changedAt.containsKey(id)

    /** True for two minutes after a change, while YouTube's listing can still carry the old cover. */
    fun changedRecently(id: String) = changedAt[id]?.let { System.currentTimeMillis() - it < 120_000 } == true

    /** Gives [playlist] the cover [jpeg], on YouTube too when it lives there. */
    fun set(playlist: Playlist, jpeg: ByteArray) = change(playlist, "Couldn't change the cover") { remote ->
        if (remote) uploaded(playlist.id, YouTube.uploadCustomThumbnailLink(playlist.id, jpeg).getOrThrow())
        else save(jpeg)
    }

    /** Back to the cover made from the playlist's songs. */
    fun remove(playlist: Playlist) = change(playlist, "Couldn't remove the cover") { remote ->
        if (remote) uploaded(playlist.id, YouTube.removeThumbnailPlaylist(playlist.id).getOrThrow()) else null
    }

    private fun change(playlist: Playlist, failed: String, newThumbnail: suspend (remote: Boolean) -> String?) {
        if (!canEdit(playlist)) return
        val id = playlist.id
        // One change per playlist at a time, or a slow first upload could land over the second
        if (_status.value[id]?.busy == true) return
        _status.update { it + (id to Status(busy = true)) }
        scope.launch {
            runCatching {
                val remote = target(playlist) == PlaylistRemoval.DELETE_OWN
                check(!remote || AuthManager.authState.value.isLoggedIn) { "sign in first, this playlist is on YouTube" }
                mutex.withLock {
                    val thumbnail = newThumbnail(remote)
                    changedAt[id] = System.currentTimeMillis()
                    DatabaseHelper.setPlaylistThumbnail(id, thumbnail)
                    sweep()
                }
            }.onSuccess {
                Timber.i("Playlist cover changed: $id")
                _status.update { it - id }
            }.onFailure { e ->
                Timber.w("$failed for $id: $e")
                _status.update { it + (id to Status(busy = false, error = "$failed: ${e.message?.take(120)}")) }
            }
        }
    }

    /** YouTube's answer usually carries the new cover's URL. When it does not, the playlist itself has it. */
    private suspend fun uploaded(id: String, answered: String?): String? =
        answered ?: YouTube.playlist(id).getOrNull()?.playlist?.thumbnail

    /** Stores a cover for a Lyrenne-only playlist. A new name each time, so no cache shows the old one. */
    private fun save(jpeg: ByteArray): String {
        dir.mkdirs()
        val name = "${UUID.randomUUID()}.jpg"
        File(dir, name).writeBytes(jpeg)
        return LOCAL + name
    }

    /**
     * For Put on YouTube: the thumbnail the new playlist's row should have. Uploads the local
     * playlist's own cover when it has one. A refusal costs the cover, never the playlist.
     */
    suspend fun carryOver(localId: String, remoteId: String): String? {
        val stored = DatabaseHelper.getPlaylistById(localId).first()?.thumbnailUrl
        val file = stored?.takeIf { it.startsWith(LOCAL) }?.let(::localFile)?.takeIf { it.exists() } ?: return webUrl(stored)
        return runCatching { uploaded(remoteId, YouTube.uploadCustomThumbnailLink(remoteId, file.readBytes()).getOrThrow()) }
            .onSuccess { changedAt[remoteId] = System.currentTimeMillis() }
            .onFailure { e ->
                Timber.w("Put on YouTube: the cover was refused: $e")
                _status.update { it + (remoteId to Status(false, "YouTube has the playlist but didn't take its cover. Add it again from the menu.")) }
            }
            .getOrNull()
    }

    /** Clears out pictures of playlists that are gone. */
    fun sweepSoon() {
        scope.launch { mutex.withLock { runCatching { sweep() }.onFailure { Timber.w("Cover cleanup failed: $it") } } }
    }

    private fun sweep() {
        // A restored backup's covers are already here, but the database naming them opens on the next start
        if (DatabaseHelper.pendingRestoreFile().exists()) return
        val files = dir.listFiles { f -> f.isFile && isCoverFile(f.name) } ?: return
        val used = DatabaseHelper.getAllPlaylistsOnce().mapNotNullTo(HashSet()) { it.thumbnailUrl?.removePrefix(LOCAL) }
        files.filter { it.name !in used }.forEach { it.delete() }
    }
}
