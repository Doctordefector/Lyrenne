package com.lyrenne.desktop.ui.screens

import com.lyrenne.desktop.ui.components.Tip
import com.lyrenne.desktop.ui.components.TrackRow
import com.lyrenne.desktop.ui.components.select
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lyrenne.desktop.playback.DesktopPlayer
import com.lyrenne.desktop.ui.components.PlayerIcons
import com.lyrenne.desktop.playback.RepeatMode
import com.lyrenne.desktop.playback.SongInfo
import kotlinx.coroutines.launch

@Composable
fun QueueScreen(
    player: DesktopPlayer,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    // No position: nothing here draws it, and it ticks five times a second.
    val state by player.select { it.copy(position = 0L) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    // Removing and clearing act at once and offer Undo, instead of asking first
    var undo by remember { mutableStateOf<QueueUndo?>(null) }
    fun withUndo(message: String, change: () -> Unit) {
        val before = player.queueSnapshot()
        change()
        undo = QueueUndo(message, before, player.queueSnapshot())
    }

    val rowHeightPx = with(androidx.compose.ui.platform.LocalDensity.current) { 56.dp.toPx() }

    // Drag-to-reorder state
    var draggedIndex by remember { mutableStateOf<Int?>(null) }
    var dragOffsetY by remember { mutableStateOf(0f) }
    var targetIndex by remember { mutableStateOf<Int?>(null) }

    // Up Next is only what is still to play; songs already played sit under their own header
    // below it (issue #33). They stay in the queue so Previous still reaches them.
    val upNextItems = remember(state.queue, state.currentIndex) {
        state.queue.withIndex().drop(state.currentIndex + 1).map { it.index to it.value }
    }
    val playedItems = remember(state.queue, state.currentIndex) {
        state.queue.withIndex().take(state.currentIndex.coerceAtLeast(0)).map { it.index to it.value }
    }

    // Where autoplay's songs start. Songs the user adds go in above them, so the header says so.
    val firstAutoplayIndex = remember(state.queue, state.currentIndex) {
        (state.currentIndex + 1 until state.queue.size).firstOrNull { state.queue[it].fromAutoplay }
    }

    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
      Box(Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Tip("Close (Esc)") {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, "Close")
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Queue",
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Spacer(Modifier.width(8.dp))
                    // A count, not an alert: Badge defaults to the error colour.
                    Badge(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    ) {
                        Text("${state.queue.size}")
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    // Shuffle button
                    Tip("Shuffle") { IconToggleButton(
                        checked = state.shuffleEnabled,
                        onCheckedChange = { player.toggleShuffle() }
                    ) {
                        Icon(
                            PlayerIcons.Shuffle,
                            contentDescription = "Shuffle",
                            tint = if (state.shuffleEnabled)
                                MaterialTheme.colorScheme.primary
                            else
                                MaterialTheme.colorScheme.onSurface
                        )
                    } }

                    // Repeat button
                    Tip("Repeat") { IconButton(onClick = { player.toggleRepeat() }) {
                        Icon(
                            when (state.repeatMode) {
                                RepeatMode.ONE -> Icons.Default.RepeatOne
                                else -> Icons.Default.Repeat
                            },
                            contentDescription = "Repeat",
                            tint = if (state.repeatMode != RepeatMode.OFF)
                                MaterialTheme.colorScheme.primary
                            else
                                MaterialTheme.colorScheme.onSurface
                        )
                    } }

                    // Clear queue button
                    Tip("Clear queue") {
                        IconButton(
                            onClick = { withUndo("Queue cleared") { player.clearQueue() } },
                            enabled = state.queue.size > 1
                        ) {
                            Icon(Icons.Default.ClearAll, "Clear queue")
                        }
                    }
                }
            }

            // Now Playing
            if (state.currentSong != null) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AsyncImage(
                            model = state.currentSong?.thumbnailUrl,
                            contentDescription = null,
                            modifier = Modifier
                                .size(56.dp)
                                .clip(RoundedCornerShape(8.dp)),
                            contentScale = ContentScale.Crop
                        )

                        Spacer(Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            // Where the playing song sits in the queue (issue #34)
                            Text(
                                if (state.currentIndex in state.queue.indices)
                                    "Now Playing · ${state.currentIndex + 1} of ${state.queue.size}"
                                else "Now Playing",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                state.currentSong?.title ?: "",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                state.currentSong?.artist ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Icon(
                            Icons.Default.GraphicEq,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))
            }

            // Up Next header
            if (upNextItems.isNotEmpty()) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Up Next",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Drag ≡ to reorder",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Queue list
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
            ) {
                itemsIndexed(
                    items = upNextItems,
                    key = { _, pair -> "${pair.second.id}_${pair.first}" }
                ) { displayIndex, (queueIndex, song) ->
                    val isDragged = draggedIndex == displayIndex
                    val isTarget = targetIndex == displayIndex

                    Column {
                        if (queueIndex == firstAutoplayIndex) {
                            AutoplayHeader()
                        }
                        QueueItem(
                            song = song,
                            player = player,
                            isDragged = isDragged,
                            isDropTarget = isTarget,
                            dragOffsetY = if (isDragged) dragOffsetY else 0f,
                            onPlay = {
                                scope.launch {
                                    player.playAtIndex(queueIndex)
                                }
                            },
                            onRemove = {
                                withUndo("Removed ${song.title}") { player.removeFromQueue(queueIndex) }
                            },
                            onDragStart = {
                                draggedIndex = displayIndex
                                dragOffsetY = 0f
                            },
                            onDrag = { deltaY ->
                                dragOffsetY += deltaY
                                // Rows are TrackRows, 56 dp each; the drag offset is in pixels
                                val draggedItems = (dragOffsetY / rowHeightPx).toInt()
                                val newTarget = (displayIndex + draggedItems).coerceIn(0, upNextItems.size - 1)
                                targetIndex = if (newTarget != displayIndex) newTarget else null
                            },
                            onDragEnd = {
                                val from = draggedIndex
                                val to = targetIndex
                                if (from != null && to != null && from != to) {
                                    val fromQueueIndex = upNextItems[from].first
                                    val toQueueIndex = upNextItems[to].first
                                    player.moveInQueue(fromQueueIndex, toQueueIndex)
                                }
                                draggedIndex = null
                                dragOffsetY = 0f
                                targetIndex = null
                            }
                        )
                    }
                }

                if (playedItems.isNotEmpty()) {
                    item(key = "played-header") {
                        Text(
                            "Played",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 8.dp, top = 16.dp, bottom = 4.dp)
                        )
                    }
                    itemsIndexed(
                        items = playedItems,
                        key = { _, pair -> "played_${pair.second.id}_${pair.first}" }
                    ) { _, (queueIndex, song) ->
                        QueueItem(
                            song = song,
                            player = player,
                            isDragged = false,
                            isDropTarget = false,
                            dragOffsetY = 0f,
                            onPlay = { scope.launch { player.playAtIndex(queueIndex) } },
                            onRemove = {
                                withUndo("Removed ${song.title}") { player.removeFromQueue(queueIndex) }
                            },
                            draggable = false,
                            onDragStart = {},
                            onDrag = {},
                            onDragEnd = {}
                        )
                    }
                }

                if (upNextItems.isEmpty() && state.queue.size <= 1) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    Icons.AutoMirrored.Filled.QueueMusic,
                                    contentDescription = null,
                                    modifier = Modifier.size(48.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    "Queue is empty",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    "Add songs from search or library",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
        QueueUndoBar(
            undo = undo,
            onUndo = { u ->
                undo = null
                player.undoQueueChange(u.before, u.after)
            },
            onTimeout = { u -> if (undo === u) undo = null },
            modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp)
        )
      }
    }
}

/** What the queue panel's Undo puts back: the queue [before] a change that left it as [after]. */
private class QueueUndo(
    val message: String,
    val before: DesktopPlayer.QueueSnapshot,
    val after: DesktopPlayer.QueueSnapshot,
)

/** "Queue cleared  Undo" for six seconds after a removal or a clear. */
@Composable
private fun QueueUndoBar(
    undo: QueueUndo?,
    onUndo: (QueueUndo) -> Unit,
    onTimeout: (QueueUndo) -> Unit,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(undo) {
        val shown = undo ?: return@LaunchedEffect
        kotlinx.coroutines.delay(6_000)
        onTimeout(shown)
    }
    // Keeps the last message on screen while it fades out
    var last by remember { mutableStateOf<QueueUndo?>(null) }
    if (undo != null) last = undo
    androidx.compose.animation.AnimatedVisibility(
        visible = undo != null,
        enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { it / 2 },
        exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.slideOutVertically { it / 2 },
        modifier = modifier
    ) {
        val u = last ?: return@AnimatedVisibility
        Surface(
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shape = MaterialTheme.shapes.extraLarge,
            shadowElevation = 6.dp
        ) {
            Row(
                Modifier.padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    u.message,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(4.dp))
                TextButton(
                    onClick = { onUndo(u) },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.inversePrimary)
                ) { Text("Undo") }
            }
        }
    }
}

/** Marks where autoplay's songs start in the queue. */
@Composable
private fun AutoplayHeader() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Default.Radio,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(8.dp))
        Text("Autoplay", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.width(8.dp))
        Text(
            "Similar songs, after anything you add",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun QueueItem(
    song: SongInfo,
    player: DesktopPlayer,
    isDragged: Boolean,
    isDropTarget: Boolean,
    dragOffsetY: Float,
    onPlay: () -> Unit,
    onRemove: () -> Unit,
    draggable: Boolean = true,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit
) {
    val bgColor = when {
        isDragged -> MaterialTheme.colorScheme.surfaceContainerHigh
        isDropTarget -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
        else -> androidx.compose.ui.graphics.Color.Transparent
    }
    TrackRow(
        song = song,
        player = player,
        onClick = onPlay,
        subtitle = if (song.suggested) "Suggested · ${song.artist}" else song.artist,
        leading = if (!draggable) null else ({
            // A dedicated handle: drag starts at once, no long press.
            Icon(
                Icons.Default.DragHandle,
                contentDescription = "Drag to reorder",
                modifier = Modifier
                    .size(24.dp)
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { onDragStart() },
                            onDrag = { change, offset ->
                                change.consume()
                                onDrag(offset.y)
                            },
                            onDragEnd = { onDragEnd() },
                            onDragCancel = { onDragEnd() }
                        )
                    },
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(8.dp))
        }),
        modifier = Modifier
            .then(
                if (isDragged) {
                    Modifier
                        .graphicsLayer { translationY = dragOffsetY }
                        .shadow(8.dp, RoundedCornerShape(8.dp))
                } else Modifier
            )
            .background(bgColor, RoundedCornerShape(8.dp))
    ) { close ->
        HorizontalDivider()
        DropdownMenuItem(
            text = { Text("Play now") },
            onClick = { onPlay(); close() },
            leadingIcon = { Icon(Icons.Default.PlayArrow, null) }
        )
        DropdownMenuItem(
            text = { Text("Remove from queue") },
            onClick = { onRemove(); close() },
            leadingIcon = { Icon(Icons.Default.RemoveCircleOutline, null) }
        )
    }
}
