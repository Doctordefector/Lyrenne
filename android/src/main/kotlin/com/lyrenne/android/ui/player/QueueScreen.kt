package com.lyrenne.android.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.playback.Repeat
import com.lyrenne.android.playback.Track
import com.lyrenne.android.ui.components.Art
import com.lyrenne.android.ui.components.Equalizer
import com.lyrenne.android.ui.components.LocalSongMenu
import com.lyrenne.android.ui.theme.LyrenneTokens
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

private val Lit = Color(0xFFECE8E2)

/** One upcoming row: a key that survives moves, where it sits in the player's queue, the song. */
private data class UpRow(val key: String, val queueIndex: Int, val track: Track)

private fun upcomingRows(now: NowPlaying): List<UpRow> {
    val seen = HashMap<String, Int>()
    return now.queue.withIndex().drop(now.queueIndex + 1).map { (i, t) ->
        val n = seen.merge(t.id, 1, Int::plus)!!
        UpRow("${t.id}#$n", i, t)
    }
}

/**
 * The whole queue over the player's backdrop: the song playing, then everything still to come.
 * Drag a row by its handle to move it, the cross removes it, a tap plays it. Autoplay's picks sit
 * under their own heading, so it is clear which songs the listener chose.
 */
@Composable
fun QueueScreen(now: NowPlaying, onClose: () -> Unit) {
    val rows = remember { mutableStateListOf<UpRow>() }
    var dragging by remember { mutableStateOf(false) }
    // Follow the player, except mid-drag, when the local order is ahead of it
    LaunchedEffect(now.queue, now.queueIndex) {
        if (!dragging) { rows.clear(); rows.addAll(upcomingRows(now)) }
    }
    val list = rememberLazyListState()
    val reorder = rememberReorderableLazyListState(list) { from, to ->
        val a = rows.indexOfFirst { it.key == from.key }
        val b = rows.indexOfFirst { it.key == to.key }
        if (a >= 0 && b >= 0) rows.add(b, rows.removeAt(a))
    }
    val openMenu = LocalSongMenu.current
    val snackbar = remember { androidx.compose.material3.SnackbarHostState() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun offerUndo(message: String, undo: () -> Unit) = scope.launch {
        snackbar.currentSnackbarData?.dismiss()
        val r = snackbar.showSnackbar(message, actionLabel = "Undo", duration = androidx.compose.material3.SnackbarDuration.Short)
        if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) undo()
    }
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Rounded.KeyboardArrowDown, "Back to player", tint = Lit, modifier = Modifier.size(32.dp)) }
            Text("Queue", style = MaterialTheme.typography.headlineSmall, color = Lit, modifier = Modifier.weight(1f))
            ToggleIcon(Icons.Rounded.Shuffle, "Shuffle", now.shuffle) { PlayerHub.toggleShuffle() }
            ToggleIcon(if (now.repeat == Repeat.One) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, repeatLabel(now.repeat), now.repeat != Repeat.Off) { PlayerHub.cycleRepeat() }
        }
        now.track?.let { t ->
            Text("Now playing", style = MaterialTheme.typography.labelLarge, color = Lit.copy(alpha = 0.7f), modifier = Modifier.padding(horizontal = LyrenneTokens.gutter, vertical = 6.dp))
            Row(
                Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(LyrenneTokens.radiusCard))
                    .background(Color.White.copy(alpha = 0.08f)).padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Art(t.artUrl, Modifier.size(48.dp))
                    if (now.isPlaying) Equalizer(Modifier.size(20.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(t.artist, style = MaterialTheme.typography.bodyMedium, color = Lit.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = LyrenneTokens.gutter, end = 8.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (rows.isEmpty()) "Nothing up next" else "Up next · ${rows.size}",
                style = MaterialTheme.typography.labelLarge, color = Lit.copy(alpha = 0.7f), modifier = Modifier.weight(1f),
            )
            if (rows.isNotEmpty()) {
                Text(
                    "Clear", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clip(CircleShape).clickable {
                        val gone = rows.map { it.track }
                        PlayerHub.clearUpcoming()
                        offerUndo("Cleared ${gone.size} songs") { PlayerHub.insertAt(PlayerHub.state.value.queueIndex + 1, gone) }
                    }.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(bottom = 24.dp)) {
            items(rows, key = { it.key }) { row ->
                ReorderableItem(reorder, key = row.key) { isDragging ->
                    Column {
                        if (row.queueIndex == now.autoplayStart && !dragging) {
                            Text(
                                "Autoplay · similar songs", style = MaterialTheme.typography.labelLarge, color = Lit.copy(alpha = 0.7f),
                                modifier = Modifier.padding(start = LyrenneTokens.gutter, top = 16.dp, bottom = 4.dp),
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth().height(LyrenneTokens.rowHeight)
                                .background(if (isDragging) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
                                .clickable { PlayerHub.playAt(row.queueIndex) }
                                .padding(start = 4.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = {},
                                modifier = Modifier.draggableHandle(
                                    onDragStarted = { dragging = true },
                                    onDragStopped = {
                                        dragging = false
                                        val to = rows.indexOfFirst { it.key == row.key }
                                        if (to >= 0) PlayerHub.move(row.queueIndex, now.queueIndex + 1 + to)
                                    },
                                ),
                            ) { Icon(Icons.Rounded.DragHandle, "Hold and drag to move", tint = Lit.copy(alpha = 0.6f)) }
                            Art(row.track.artUrl, Modifier.size(44.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(row.track.title, style = MaterialTheme.typography.titleMedium, color = Lit, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(row.track.artist, style = MaterialTheme.typography.bodyMedium, color = Lit.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            com.lyrenne.android.ui.components.MoreButton { openMenu(row.track) }
                            IconButton(onClick = {
                                PlayerHub.removeAt(row.queueIndex)
                                offerUndo("Removed ${row.track.title}") { PlayerHub.insertAt(row.queueIndex, listOf(row.track)) }
                            }) {
                                Icon(Icons.Rounded.Close, "Remove from queue", tint = Lit.copy(alpha = 0.6f))
                            }
                        }
                    }
                }
            }
        }
    }
    androidx.compose.material3.SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }
}

fun repeatLabel(r: Repeat) = when (r) {
    Repeat.Off -> "Repeat is off"
    Repeat.All -> "Repeating the queue"
    Repeat.One -> "Repeating this song"
}

/** Shuffle and repeat: gold with a small dot under them when on, as the look spec asks. */
@Composable
fun ToggleIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, on: Boolean, size: androidx.compose.ui.unit.Dp = 26.dp, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(52.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, description, tint = if (on) MaterialTheme.colorScheme.primary else Lit.copy(alpha = 0.75f), modifier = Modifier.size(size))
            Spacer(Modifier.height(3.dp))
            Box(Modifier.size(4.dp).clip(CircleShape).background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent))
        }
    }
}
