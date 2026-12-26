package com.lyrenne.desktop.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lyrenne.desktop.db.DatabaseHelper
import com.lyrenne.desktop.download.DownloadManager
import com.lyrenne.desktop.download.DownloadProgress
import com.lyrenne.desktop.download.DownloadStatus
import kotlinx.coroutines.flow.map

/** Where an album's or playlist's songs stand on this PC, for its download button. */
internal sealed interface CollectionDownload {
    data object None : CollectionDownload
    /** Some are queued or downloading; [done] of [total] are on disk. */
    data class Working(val done: Int, val total: Int) : CollectionDownload {
        val share: Float get() = if (total > 0) done.toFloat() / total else 0f
    }
    /** Nothing is working and [failed] gave up after their retries. */
    data class Failed(val failed: Int) : CollectionDownload
    data object All : CollectionDownload
}

/**
 * [ids]' state. [complete] is false while a playlist has pages still to load: then "all on disk"
 * cannot be known, and the button stays a download button.
 */
internal fun collectionDownloadState(
    ids: List<String>,
    downloaded: Set<String>,
    progress: Map<String, DownloadProgress>,
    complete: Boolean = true,
): CollectionDownload {
    val unique = ids.distinct()
    if (unique.isEmpty()) return CollectionDownload.None
    val rest = unique.filter { it !in downloaded }
    if (rest.isEmpty()) return if (complete) CollectionDownload.All else CollectionDownload.None
    val statuses = rest.map { progress[it]?.status }
    fun DownloadStatus?.working() =
        this == DownloadStatus.PENDING || this == DownloadStatus.DOWNLOADING || this == DownloadStatus.RETRYING
    return when {
        // Only this collection's own download: a few of its songs queued by another playlist they
        // share leave its button a plain Download for the rest. COMPLETED is a song landing on disk
        // just before `downloaded` hears of it.
        statuses.any { !it.working() && it != DownloadStatus.ERROR && it != DownloadStatus.COMPLETED } -> CollectionDownload.None
        statuses.any { it.working() } -> CollectionDownload.Working(unique.size - rest.size, unique.size)
        else -> CollectionDownload.Failed(statuses.count { it == DownloadStatus.ERROR })
    }
}

/** Downloading this many songs or more asks first. */
internal const val COLLECTION_CONFIRM_FROM = 10

/**
 * The download button of a whole album or playlist. Download asks first when it is more than a
 * handful of songs; while it works the button is a progress ring with a stop square, and pressing
 * it offers to stop; failed songs offer Retry; once everything is on this PC it offers to remove
 * them. None of it needs a trip to Library, Downloads. The Android app's button does the same.
 *
 * [onDownload] queues the songs (a playlist loads its remaining pages first).
 */
@Composable
fun CollectionDownloadButton(
    songIds: List<String>,
    title: String,
    onDownload: () -> Unit,
    complete: Boolean = true,
) {
    val downloaded by remember {
        DatabaseHelper.getDownloadedSongs().map { songs -> songs.mapTo(HashSet()) { it.id } }
    }.collectAsState(initial = emptySet())
    val progress by DownloadManager.activeDownloads.collectAsState()
    val state = remember(songIds, downloaded, progress, complete) {
        collectionDownloadState(songIds, downloaded, progress, complete)
    }
    val left = remember(songIds, downloaded) { songIds.distinct().count { it !in downloaded } }
    var ask by remember { mutableStateOf<String?>(null) }

    val tip = when (state) {
        is CollectionDownload.Working -> "Downloading ${state.done} of ${state.total}. Press to stop"
        is CollectionDownload.Failed -> "${state.failed} failed. Press to retry"
        CollectionDownload.All -> "Downloaded. Press to remove"
        CollectionDownload.None -> "Download all"
    }
    Tip(tip) {
        IconButton(onClick = {
            when (state) {
                is CollectionDownload.Working -> ask = "stop"
                is CollectionDownload.Failed -> DownloadManager.retryDownloads(songIds)
                CollectionDownload.All -> ask = "remove"
                CollectionDownload.None -> when {
                    !complete || left >= COLLECTION_CONFIRM_FROM -> ask = "download"
                    left > 0 -> onDownload()
                }
            }
        }) {
            when (state) {
                is CollectionDownload.Working -> Box(contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        progress = { state.share.coerceAtLeast(0.04f) },
                        modifier = Modifier.size(26.dp),
                        strokeWidth = 2.5.dp,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    )
                    Icon(Icons.Default.Stop, tip, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                }
                is CollectionDownload.Failed -> Icon(Icons.Default.SyncProblem, tip, tint = MaterialTheme.colorScheme.error)
                CollectionDownload.All -> Icon(Icons.Default.DownloadDone, tip, tint = MaterialTheme.colorScheme.primary)
                CollectionDownload.None -> Icon(Icons.Default.Download, tip)
            }
        }
    }

    when (ask) {
        // Not ConfirmDialog: that one is for destructive steps and paints its button red
        "download" -> AlertDialog(
            onDismissRequest = { ask = null },
            title = { Text(if (complete) "Download $left songs?" else "Download all of $title?") },
            text = {
                Text(
                    "From $title. They download three at a time while you keep listening. " +
                        "Press the download button again to stop."
                )
            },
            confirmButton = { TextButton(onClick = { ask = null; onDownload() }) { Text("Download") } },
            dismissButton = { TextButton(onClick = { ask = null }) { Text("Cancel") } }
        )
        "stop" -> ConfirmDialog(
            title = "Stop downloading?",
            text = "Songs from $title already on this PC stay. The rest stop now.",
            confirmLabel = "Stop",
            onConfirm = { DownloadManager.cancelDownloads(songIds) },
            onDismiss = { ask = null }
        )
        "remove" -> ConfirmDialog(
            title = "Remove these downloads?",
            text = "The ${songIds.distinct().size} songs from $title are deleted from this PC and play from YouTube again.",
            confirmLabel = "Remove",
            onConfirm = { DownloadManager.deleteDownloads(songIds) },
            onDismiss = { ask = null }
        )
    }
}
