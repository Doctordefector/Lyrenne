package com.lyrenne.desktop.ui.components

import androidx.compose.runtime.Composable
import com.lyrenne.desktop.db.Playlist
import com.lyrenne.desktop.sync.PlaylistRemoval
import com.lyrenne.desktop.sync.YouTubeWrites
import com.lyrenne.desktop.sync.playlistRemoval

/** How removing this playlist works, or null for the ones YouTube makes itself, which cannot be removed. */
fun Playlist.removal(): PlaylistRemoval? = playlistRemoval(id, browseId, bookmarkedAt, isEditable != 0L)

/** The menu label: someone else's playlist is only taken out of the library, never deleted. */
val PlaylistRemoval.label: String
    get() = if (this == PlaylistRemoval.REMOVE_SAVED) "Remove from library" else "Delete playlist"

/** Asks before a playlist goes, saying what that means for this one. The one dialog every screen uses. */
@Composable
fun DeletePlaylistDialog(playlist: Playlist, onConfirmed: () -> Unit = {}, onDismiss: () -> Unit) {
    val removal = playlist.removal() ?: return
    val name = playlist.name.ifBlank { "This playlist" }
    ConfirmDialog(
        title = if (removal == PlaylistRemoval.REMOVE_SAVED) "Remove from library?" else "Delete playlist?",
        text = when (removal) {
            PlaylistRemoval.LOCAL -> "\"$name\" is deleted from Lyrenne. The songs stay in your library."
            PlaylistRemoval.DELETE_OWN -> "\"$name\" is deleted here and on YouTube, for all your devices. The songs stay in your library."
            PlaylistRemoval.REMOVE_SAVED -> "\"$name\" leaves your library here and on YouTube. The playlist itself is not deleted."
        },
        confirmLabel = if (removal == PlaylistRemoval.REMOVE_SAVED) "Remove" else "Delete",
        onConfirm = {
            YouTubeWrites.removePlaylist(playlist)
            onConfirmed()
        },
        onDismiss = onDismiss
    )
}
