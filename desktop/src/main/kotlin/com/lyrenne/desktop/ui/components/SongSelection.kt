package com.lyrenne.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lyrenne.desktop.playback.DesktopPlayer
import com.lyrenne.desktop.playback.SongInfo

/**
 * Ctrl+click (Cmd on a Mac) on any [TrackRow] picks songs; the bar at the bottom of the window then
 * queues them all at once, in the order they were picked. A plain click drops the pick and does
 * what it always did. One global pick rather than one per list: TrackRow is drawn by every song
 * list, so this needs no change at any call site, and a pick can span a search and an album.
 */
object SongSelection {
    /** In the order the songs were picked; ids are unique. */
    val songs = mutableStateListOf<SongInfo>()

    fun contains(id: String) = songs.any { it.id == id }

    fun toggle(song: SongInfo) {
        val i = songs.indexOfFirst { it.id == song.id }
        if (i >= 0) songs.removeAt(i) else songs.add(song)
    }

    fun clear() = songs.clear()

    /** Appends the picks to the queue in pick order, then drops the pick. */
    fun addToQueue(player: DesktopPlayer) {
        songs.toList().forEach { player.addToQueue(it) }
        clear()
    }

    /** Puts the picks straight after the playing song, still in pick order, then drops the pick. */
    fun playNext(player: DesktopPlayer) {
        // Each insert lands right after the playing song, so going backwards keeps the order.
        songs.toList().asReversed().forEach { player.addToQueueNext(it) }
        clear()
    }
}

@Composable
fun SongSelectionBar(player: DesktopPlayer, modifier: Modifier = Modifier) {
    val count = SongSelection.songs.size
    AnimatedVisibility(
        visible = count > 0,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier
    ) {
        Surface(
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shape = MaterialTheme.shapes.extraLarge,
            shadowElevation = 6.dp
        ) {
            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (count == 1) "1 song selected" else "$count songs selected",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.width(8.dp))
                val accent = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.inversePrimary)
                TextButton(onClick = { SongSelection.playNext(player) }, colors = accent) {
                    Icon(Icons.AutoMirrored.Filled.PlaylistPlay, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Play next")
                }
                TextButton(onClick = { SongSelection.addToQueue(player) }, colors = accent) {
                    Icon(Icons.AutoMirrored.Filled.QueueMusic, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add to queue")
                }
                Tip("Clear selection") {
                    IconButton(onClick = SongSelection::clear) {
                        Icon(Icons.Default.Close, "Clear selection", Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}
