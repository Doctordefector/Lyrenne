package com.lyrenne.android.screens.deck

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.lyrenne.android.lyrics.LyricsRepository
import com.lyrenne.android.lyrics.lineAt
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.desktop.lyrics.LyricLine

/** The synced lyrics of [now], or null while there are none (loading, not found, nothing playing). */
@Composable
internal fun syncedLines(now: NowPlaying): List<LyricLine>? {
    val lyrics by LyricsRepository.state.collectAsState()
    return lyrics.lines?.takeIf { lyrics.songId == now.track?.id && it.isNotEmpty() }
}

/** What to say in place of lyrics. */
@Composable
internal fun lyricsStatus(now: NowPlaying): String {
    val lyrics by LyricsRepository.state.collectAsState()
    return when {
        now.track == null -> "Play something to see its lyrics here"
        lyrics.loading -> "Finding lyrics..."
        else -> "No synced lyrics for this one"
    }
}

/**
 * Big synced lyrics for reading at a glance from a game: the line being sung bright and bold a
 * little above the middle, the rest dimmed. Tapping a line seeks to it; each line is at least
 * [MinTouch] tall so a thumb finds the one it meant.
 */
@Composable
internal fun DeckLyrics(now: NowPlaying, modifier: Modifier = Modifier) {
    val lines = syncedLines(now)
    if (lines == null) {
        Box(modifier.padding(24.dp), contentAlignment = Alignment.Center) {
            Text(
                lyricsStatus(now),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        return
    }
    val position = rememberLivePosition(now)
    // Changes once per line, so the list recomposes per line and not per frame
    val current by remember(lines) { derivedStateOf { lines.lineAt(position.value) } }
    val list = rememberLazyListState()
    BoxWithConstraints(modifier) {
        // Wider decks (the Retroid Duo's 4.5" bottom screen) take the bigger size
        val style = if (maxWidth >= 520.dp) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall
        val readingLine = maxHeight * 0.36f
        LaunchedEffect(current) {
            // Leave the list alone while a thumb is scrolling it
            if (current >= 0 && !list.isScrollInProgress) list.animateScrollToItem(current)
        }
        // With the top padding at the reading line, scrolling item i to the top puts it there,
        // and the bottom padding lets the last line reach it too
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            contentPadding = PaddingValues(top = readingLine, bottom = maxHeight - readingLine),
        ) {
            itemsIndexed(lines) { i, line ->
                val color by animateColorAsState(
                    when {
                        i == current -> MaterialTheme.colorScheme.onSurface
                        i < current -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                    },
                    label = "line",
                )
                Box(
                    Modifier.fillMaxWidth().heightIn(min = MinTouch)
                        .padding(horizontal = 8.dp)
                        .clip(MaterialTheme.shapes.large)
                        .clickable { PlayerHub.seekTo(line.timeMs) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        line.text.ifBlank { "..." },
                        style = style,
                        color = color,
                        fontWeight = if (i == current) FontWeight.Bold else FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}
