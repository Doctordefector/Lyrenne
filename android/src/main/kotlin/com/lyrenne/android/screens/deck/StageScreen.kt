package com.lyrenne.android.screens.deck

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lyrenne.android.lyrics.LyricsRepository
import com.lyrenne.android.lyrics.lineAt
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.playback.PlayerHub

/**
 * The view for a large extra screen above the one Lyrenne runs on (Pocket DS, Retroid Duo and the
 * add-on): nothing to press, everything to look at. Big cover, title and artist, the line being
 * sung with the next one under it, and the visualizer. Side by side on a wide panel, stacked on a
 * tall one.
 */
@Composable
fun StageScreen(modifier: Modifier = Modifier) {
    val now by PlayerHub.state.collectAsState()
    KeepScreenOnWhilePlaying(now.isPlaying)
    LaunchedEffect(now.track?.id) { LyricsRepository.request(now.track) }
    BoxWithConstraints(modifier.background(MaterialTheme.colorScheme.background).padding(32.dp)) {
        if (maxWidth > maxHeight) {
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                StageArt(now, Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true))
                Spacer(Modifier.width(40.dp))
                StageText(now, Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                StageArt(now, Modifier.fillMaxWidth(0.8f).aspectRatio(1f))
                Spacer(Modifier.height(32.dp))
                StageText(now, Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}

@Composable
private fun StageArt(now: NowPlaying, modifier: Modifier) {
    AsyncImage(
        model = now.track?.artUrl,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier.clip(MaterialTheme.shapes.extraLarge).background(MaterialTheme.colorScheme.surfaceContainerHigh),
    )
}

@Composable
private fun StageText(now: NowPlaying, modifier: Modifier) {
    val position = rememberLivePosition(now)
    val accent = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Column(modifier) {
        Spacer(Modifier.weight(1f))
        Text(
            now.track?.title ?: "Nothing playing",
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            now.error ?: now.track?.artist.orEmpty(),
            style = MaterialTheme.typography.headlineSmall,
            color = if (now.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(28.dp))
        StageLyric(now, position)
        Spacer(Modifier.weight(1f))
        Visualizer(now.isPlaying, Modifier.fillMaxWidth().height(96.dp), bars = 41)
        Spacer(Modifier.height(16.dp))
        Box(
            Modifier.fillMaxWidth().height(6.dp).drawBehind {
                val fraction = if (now.durationMs > 0) (position.value.toFloat() / now.durationMs).coerceIn(0f, 1f) else 0f
                val r = CornerRadius(size.height / 2)
                drawRoundRect(track, cornerRadius = r)
                drawRoundRect(accent, size = Size(size.width * fraction, size.height), cornerRadius = r)
            }
        )
    }
}

/** The line being sung, bright, and the next one dimmed beneath it; crossfades line to line. */
@Composable
private fun StageLyric(now: NowPlaying, position: androidx.compose.runtime.State<Long>) {
    val lines = syncedLines(now) ?: return
    val current by remember(lines) { derivedStateOf { lines.lineAt(position.value) } }
    AnimatedContent(
        targetState = current,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "stageLine",
    ) { i ->
        Column {
            Text(
                lines.getOrNull(i)?.text?.ifBlank { "..." } ?: "...",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            lines.getOrNull(i + 1)?.text?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(8.dp))
                Text(
                    it,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
