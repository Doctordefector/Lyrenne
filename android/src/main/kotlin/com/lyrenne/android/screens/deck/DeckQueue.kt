package com.lyrenne.android.screens.deck

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.playback.Track

/** The queue, the playing song highlighted and kept in view; tap a row to play it. */
@Composable
internal fun DeckQueue(now: NowPlaying, modifier: Modifier = Modifier) {
    if (now.queue.isEmpty()) {
        Box(modifier.padding(24.dp), contentAlignment = Alignment.Center) {
            Text("Nothing queued", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    // One row of what already played stays above the current song, so the list reads as a queue
    val anchor = (now.queueIndex - 1).coerceAtLeast(0)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = anchor)
    LaunchedEffect(now.queueIndex) {
        if (now.queueIndex >= 0 && !list.isScrollInProgress) list.animateScrollToItem(anchor)
    }
    LazyColumn(modifier, state = list, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
        // Index in the key: a queue can hold the same song twice, and Compose throws on duplicate keys
        itemsIndexed(now.queue, key = { i, t -> "$i:${t.id}" }) { i, track ->
            QueueRow(track, current = i == now.queueIndex) { PlayerHub.playAt(i) }
        }
    }
}

@Composable
private fun QueueRow(track: Track, current: Boolean, onClick: () -> Unit) {
    val onRow = if (current) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .clip(MaterialTheme.shapes.large)
            .background(if (current) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = track.artUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(48.dp).clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (current) FontWeight.Bold else FontWeight.Medium,
                color = onRow,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                track.artist,
                style = MaterialTheme.typography.bodyMedium,
                color = if (current) onRow.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (current) {
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Rounded.GraphicEq, "Playing", tint = MaterialTheme.colorScheme.primary)
        }
    }
}
