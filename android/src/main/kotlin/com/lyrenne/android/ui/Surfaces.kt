package com.lyrenne.android.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lyrenne.android.lyrics.LyricsRepository
import com.lyrenne.android.lyrics.lineAt
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.playback.PlayerHub

/**
 * The building blocks every Lyrenne surface is made of: the phone screen, the bottom screen of a
 * dual-screen handheld, a foldable's lower half. Each takes the shared state, so any of them can
 * be put on any display.
 */

@Composable
fun NowPlayingCard(now: NowPlaying, artSize: Dp, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        AsyncImage(
            model = now.track?.artUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(artSize).clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                now.track?.title ?: "Nothing playing",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                now.track?.artist.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun Transport(now: NowPlaying, modifier: Modifier = Modifier, big: Boolean = false) {
    val size = if (big) 64.dp else 52.dp
    Column(modifier) {
        now.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 6.dp))
        }
        if (now.durationMs > 0) {
            LinearProgressIndicator(
                progress = { (now.positionMs.toFloat() / now.durationMs).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { PlayerHub.previous() }) { Icon(Icons.Rounded.SkipPrevious, "Previous") }
            FilledIconButton(onClick = { PlayerHub.togglePlay() }, modifier = Modifier.size(size), shape = CircleShape) {
                Icon(if (now.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (now.isPlaying) "Pause" else "Play")
            }
            IconButton(onClick = { PlayerHub.next() }) { Icon(Icons.Rounded.SkipNext, "Next") }
        }
    }
}

/**
 * Synced lyrics, the current line held a third of the way down. Tapping a line seeks to it.
 * [textSize] scales the whole view, so the same composable serves a 3.9" bottom screen and a tablet.
 */
@Composable
fun LyricsView(now: NowPlaying, modifier: Modifier = Modifier, textSize: TextUnit = 22.sp) {
    val lyrics by LyricsRepository.state.collectAsState()
    LaunchedEffect(now.track?.id) { LyricsRepository.request(now.track) }
    val lines = lyrics.lines?.takeIf { lyrics.songId == now.track?.id }
    if (lines.isNullOrEmpty()) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text(
                when {
                    now.track == null -> ""
                    lyrics.loading -> "Finding lyrics..."
                    else -> "No synced lyrics for this one"
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        return
    }
    val current = lines.lineAt(now.positionMs)
    val list = rememberLazyListState()
    LaunchedEffect(current) {
        if (current >= 0) list.animateScrollToItem(current, scrollOffset = -list.layoutInfo.viewportSize.height / 3)
    }
    // Padding a third of the height lets the first and last lines reach the reading position,
    // in a 140 dp strip as well as on a full screen
    BoxWithConstraints(modifier) {
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(vertical = maxHeight / 3)) {
        itemsIndexed(lines) { i, line ->
            val color by animateColorAsState(
                when {
                    i == current -> MaterialTheme.colorScheme.onSurface
                    i < current -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                label = "line",
            )
            Text(
                line.text.ifBlank { "..." },
                color = color,
                fontSize = textSize,
                lineHeight = textSize * 1.3f,
                fontWeight = if (i == current) FontWeight.Bold else FontWeight.SemiBold,
                textAlign = TextAlign.Start,
                modifier = Modifier.fillMaxWidth().clickable { PlayerHub.seekTo(line.timeMs) }
                    .padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }
    }
    }
}

/** The whole player in one column: card, lyrics filling the middle, transport at the bottom. */
@Composable
fun DeckPlayer(modifier: Modifier = Modifier, lyricsSize: TextUnit = 22.sp) {
    val now by PlayerHub.state.collectAsState()
    Column(modifier.fillMaxSize().padding(16.dp)) {
        NowPlayingCard(now, artSize = 56.dp)
        LyricsView(now, Modifier.weight(1f).fillMaxWidth(), lyricsSize)
        Transport(now, Modifier.fillMaxWidth())
    }
}
