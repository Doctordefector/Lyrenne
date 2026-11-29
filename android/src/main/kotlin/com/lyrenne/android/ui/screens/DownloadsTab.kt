package com.lyrenne.android.ui.screens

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lyrenne.android.download.ActiveDownload
import com.lyrenne.android.download.DownloadRules
import com.lyrenne.android.download.DownloadStatus
import com.lyrenne.android.download.Downloads
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.ui.PlaySource
import com.lyrenne.android.ui.components.Art
import com.lyrenne.android.ui.components.SectionTitle
import com.lyrenne.android.ui.components.TrackRow
import com.lyrenne.android.ui.components.formatTime
import com.lyrenne.android.ui.theme.LyrenneTokens

/**
 * Library's Downloads: what is still on its way (with progress, cancel and retry), then every song
 * on the phone, playable with no connection. Tapping a song plays the list on from it, like the
 * desktop's Downloads tab.
 */
@Composable
fun DownloadsTab() {
    val done by Downloads.done.collectAsState()
    val active by Downloads.active.collectAsState()
    val playing = PlayerHub.state.collectAsState().value.track?.id
    val songs = androidx.compose.runtime.remember(done) { done.values.map { it.track.toTrack() } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = BottomClearance)) {
        if (active.isNotEmpty()) {
            item {
                val failed = active.values.count { it.status is DownloadStatus.Failed }
                val working = active.size - failed
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle(
                        if (working > 0) "Downloading $working" else "Did not download", Modifier.weight(1f),
                        actionLabel = if (working > 0) "Cancel all" else "Clear", onMore = { Downloads.cancelAll() },
                    )
                }
                if (failed > 0) {
                    Text(
                        "$failed did not download. Retry them", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = LyrenneTokens.gutter).clip(CircleShape).clickable { Downloads.retryFailed() }.padding(vertical = 6.dp),
                    )
                }
            }
            items(active.values.toList(), key = { "a" + it.track.id }) { a -> ActiveRow(a) }
            item { Spacer(Modifier.height(LyrenneTokens.sectionGap)) }
        }
        if (songs.isEmpty()) {
            if (active.isEmpty()) item { EmptyDownloads() }
            return@LazyColumn
        }
        item {
            Row(Modifier.fillMaxWidth().padding(start = LyrenneTokens.gutter, end = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${songs.size} ${if (songs.size == 1) "song" else "songs"} · ${DownloadRules.size(done.values.sumOf { it.bytes })}",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { PlaySource.shuffle(songs, "Downloads") }) {
                    Icon(Icons.Rounded.Shuffle, "Shuffle", tint = MaterialTheme.colorScheme.onSurface)
                }
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).clickable { PlaySource.play(songs, 0, "Downloads") },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.PlayArrow, "Play", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(26.dp)) }
            }
        }
        itemsIndexed(songs, key = { _, t -> "d" + t.id }) { i, t ->
            TrackRow(t, t.id == playing, onClick = { PlaySource.play(songs, i, "Downloads") }, trailing = t.durationMs.takeIf { it > 0 }?.let(::formatTime))
        }
    }
}

@Composable
private fun ActiveRow(a: ActiveDownload) {
    val status = a.status
    Row(Modifier.fillMaxWidth().height(LyrenneTokens.rowHeight).padding(start = LyrenneTokens.gutter, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Art(a.track.artUrl, Modifier.size(48.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(a.track.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            when (status) {
                is DownloadStatus.Running -> {
                    Spacer(Modifier.height(6.dp))
                    val track = MaterialTheme.colorScheme.surfaceContainerHighest
                    if (status.progress >= 0) LinearProgressIndicator(
                        progress = { status.progress }, color = MaterialTheme.colorScheme.primary, trackColor = track,
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                    ) else LinearProgressIndicator(color = MaterialTheme.colorScheme.primary, trackColor = track, modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)))
                }
                is DownloadStatus.Failed -> Text(status.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, maxLines = 1, overflow = TextOverflow.Ellipsis)
                DownloadStatus.Waiting -> Text("Waiting", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (status is DownloadStatus.Failed) {
            IconButton(onClick = { Downloads.retry(a.track.id) }) { Icon(Icons.Rounded.Refresh, "Retry", tint = MaterialTheme.colorScheme.primary) }
        }
        IconButton(onClick = { Downloads.cancel(a.track.id) }) { Icon(Icons.Rounded.Close, "Cancel", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun EmptyDownloads() {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Rounded.DownloadForOffline, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(12.dp))
        Text("Nothing downloaded yet", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(6.dp))
        Text(
            "Download songs, albums and playlists to play them with no connection. Look for the download button on any album or playlist, or in a song's menu.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}
