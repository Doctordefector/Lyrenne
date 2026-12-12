package com.lyrenne.android.ui.components

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SyncProblem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lyrenne.android.download.DownloadStatus
import com.lyrenne.android.download.Downloads
import com.lyrenne.android.library.Likes
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.playback.Track
import com.lyrenne.android.ui.Catalog
import com.lyrenne.android.ui.Item
import com.lyrenne.android.ui.PlaySource
import com.lyrenne.android.ui.theme.LyrenneTokens
import com.metrolist.innertube.YouTube
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Writes to the listener's YouTube account run here, so leaving a screen cannot cut one in half. */
private val writes = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main)

/** Opens the song menu for a track. The shell provides it, so any row anywhere can ask. */
val LocalSongMenu = staticCompositionLocalOf<(Track) -> Unit> { {} }

/**
 * Every song row in the app: [SongRow] plus the song menu (the ⋮ button and a long press) and a
 * small gold mark on songs that are on the phone.
 */
@Composable
fun TrackRow(track: Track, playing: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, trailing: String? = null) {
    val openMenu = LocalSongMenu.current
    val context = LocalContext.current
    val downloaded = Downloads.done.collectAsState().value.containsKey(track.id)
    val liked = Likes.liked.collectAsState().value.contains(track.id)
    SwipeActions(
        // Swipe right: plays next. Swipe left: like (or remove the like)
        startIcon = Icons.Rounded.PlaylistPlay, startLabel = "Play next",
        onStart = { PlayerHub.playNext(listOf(track)); context.say("Plays next") },
        endIcon = if (liked) Icons.Rounded.FavoriteBorder else Icons.Rounded.Favorite, endLabel = if (liked) "Remove like" else "Like",
        onEnd = { Likes.toggle(track.id); context.say(if (liked) "Like removed" else "Liked") },
        modifier = modifier,
    ) {
        SongRow(
            track.title, track.artist, track.artUrl, playing, onClick,
            trailing = trailing,
            downloaded = downloaded,
            onMore = { openMenu(track) },
        )
    }
}

/**
 * A row that can be swiped sideways for two quick actions, revealing what each does as it moves.
 * Past the threshold it ticks (haptics) and the action runs on release; the row then springs back.
 * Both actions are also offered to screen readers, since a swipe is not discoverable by them.
 */
@Composable
fun SwipeActions(
    startIcon: ImageVector, startLabel: String, onStart: () -> Unit,
    endIcon: ImageVector, endLabel: String, onEnd: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val offset = remember { androidx.compose.animation.core.Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val threshold = with(density) { 88.dp.toPx() }
    val limit = with(density) { 140.dp.toPx() }
    var armed by remember { mutableStateOf(false) }
    Box(
        modifier.fillMaxWidth().semantics {
            customActions = listOf(
                CustomAccessibilityAction(startLabel) { onStart(); true },
                CustomAccessibilityAction(endLabel) { onEnd(); true },
            )
        }
    ) {
        val x = offset.value
        if (x != 0f) {
            val right = x > 0
            Row(
                Modifier.matchParentSize().background(if (armed) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(horizontal = LyrenneTokens.gutter),
                horizontalArrangement = if (right) Arrangement.Start else Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val tint = if (armed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                if (right) { Icon(startIcon, null, tint = tint); Spacer(Modifier.width(8.dp)); Text(startLabel, style = MaterialTheme.typography.labelLarge, color = tint) }
                else { Text(endLabel, style = MaterialTheme.typography.labelLarge, color = tint); Spacer(Modifier.width(8.dp)); Icon(endIcon, null, tint = tint) }
            }
        }
        Box(
            Modifier.fillMaxWidth()
                .offset { androidx.compose.ui.unit.IntOffset(offset.value.roundToInt(), 0) }
                // Opaque only while moving, so the reveal hides behind it; at rest the row stays
                // see-through over whatever the screen draws (art washes, cards)
                .then(if (offset.value != 0f) Modifier.background(MaterialTheme.colorScheme.background) else Modifier)
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { d ->
                        val next = (offset.value + d).coerceIn(-limit, limit)
                        scope.launch { offset.snapTo(next) }
                        val nowArmed = kotlin.math.abs(next) >= threshold
                        if (nowArmed != armed) {
                            armed = nowArmed
                            if (nowArmed) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                        }
                    },
                    onDragStopped = {
                        val v = offset.value
                        if (v >= threshold) onStart() else if (v <= -threshold) onEnd()
                        armed = false
                        offset.animateTo(0f, androidx.compose.animation.core.spring(dampingRatio = 0.8f))
                    },
                )
        ) { content() }
    }
}

private fun Context.say(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

/**
 * The one song menu: play next, add to queue, start radio, like, download, add to playlist, share.
 * A bottom sheet, the gesture everyone already knows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongMenuSheet(track: Track, signedIn: Boolean, onDismiss: () -> Unit, onAddToPlaylist: (Track) -> Unit) {
    val context = LocalContext.current
    val liked = Likes.liked.collectAsState().value.contains(track.id)
    val done = Downloads.done.collectAsState().value.containsKey(track.id)
    val active = Downloads.active.collectAsState().value[track.id]
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
            Row(Modifier.padding(horizontal = LyrenneTokens.gutter, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Art(track.artUrl, Modifier.size(56.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(track.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.artist, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { Likes.toggle(track.id) }) {
                    Icon(
                        if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (liked) "Remove like" else "Like",
                        tint = if (liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            MenuRow(Icons.Rounded.PlaylistPlay, "Play next") {
                PlayerHub.playNext(listOf(track)); context.say("Plays next"); onDismiss()
            }
            MenuRow(Icons.Rounded.QueueMusic, "Add to queue") {
                PlayerHub.addToQueue(listOf(track)); context.say("Added to the queue"); onDismiss()
            }
            MenuRow(Icons.Rounded.Sensors, "Start radio") {
                PlaySource.label.value = "${track.title} radio"
                PlayerHub.startRadio(track); onDismiss()
            }
            when {
                done -> MenuRow(Icons.Rounded.DownloadDone, "Remove download", tint = MaterialTheme.colorScheme.primary) {
                    Downloads.delete(track.id); onDismiss()
                }
                active != null -> {
                    val status = active.status
                    val label = when (status) {
                        is DownloadStatus.Running -> if (status.progress >= 0) "Downloading ${(status.progress * 100).toInt()}%, tap to cancel" else "Downloading, tap to cancel"
                        is DownloadStatus.Failed -> "Download failed, tap to cancel"
                        DownloadStatus.Waiting -> "Waiting to download, tap to cancel"
                    }
                    MenuRow(Icons.Rounded.Close, label) { Downloads.cancel(track.id); onDismiss() }
                }
                else -> MenuRow(Icons.Rounded.Download, "Download") {
                    Downloads.enqueue(listOf(track)); context.say("Downloading"); onDismiss()
                }
            }
            if (signedIn) MenuRow(Icons.Rounded.PlaylistAdd, "Add to playlist") { onAddToPlaylist(track) }
            MenuRow(Icons.Rounded.Share, "Share") {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, track.title)
                    .putExtra(Intent.EXTRA_TEXT, "${track.title} by ${track.artist}\nhttps://music.youtube.com/watch?v=${track.id}")
                context.startActivity(Intent.createChooser(send, null))
                onDismiss()
            }
        }
    }
}

@Composable
private fun MenuRow(icon: ImageVector, label: String, tint: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClick = onClick).padding(horizontal = LyrenneTokens.gutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(20.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

/**
 * The listener's YouTube playlists to add a song to, plus a new one. Each add is one tap by the
 * listener, sent once, nothing queued or repeated behind their back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToPlaylistSheet(track: Track, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var playlists by remember { mutableStateOf<List<Item.Collection>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var naming by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        Catalog.libraryPlaylists()
            // Liked Music and other auto playlists cannot be added to
            .onSuccess { list -> playlists = list.filterIsInstance<Item.Collection>().filter { it.kind == Item.Kind.Playlist && it.id != "LM" && !it.id.startsWith("SE") } }
            .onFailure { error = it.message }
    }
    // On the app's scope, not the sheet's: closing the sheet mid-request must not leave a new
    // playlist on YouTube with the song never added. One request at a time, so a double tap
    // cannot add the song twice.
    fun add(id: String, title: String) {
        if (busy) return
        busy = true
        writes.launch {
            val ok = withContext(Dispatchers.IO) {
                YouTube.addToPlaylist(id, track.id).getOrNull()?.status?.value?.let { it in 200..299 } == true
            }
            busy = false
            context.say(if (ok) "Added to $title" else "YouTube did not take that. Try again in a moment.")
            if (ok) onDismiss()
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.navigationBarsPadding()) {
            Text("Add to playlist", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = LyrenneTokens.gutter, vertical = 8.dp))
            MenuRow(Icons.Rounded.Add, "New playlist", tint = MaterialTheme.colorScheme.primary) { naming = true }
            val list = playlists
            when {
                error != null -> Text("Your playlists did not load. $error", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(LyrenneTokens.gutter))
                list == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = MaterialTheme.colorScheme.primary) }
                else -> LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(list) { p ->
                        Row(
                            Modifier.fillMaxWidth().height(LyrenneTokens.rowHeight).clickable(enabled = !busy) { add(p.id, p.title) }.padding(horizontal = LyrenneTokens.gutter),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Art(p.artUrl, Modifier.size(44.dp))
                            Spacer(Modifier.width(14.dp))
                            Text(p.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
    if (naming) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text("New playlist") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, placeholder = { Text("Name") }) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && !busy, onClick = {
                    naming = false
                    busy = true
                    val title = name.trim()
                    writes.launch {
                        val id = withContext(Dispatchers.IO) { runCatching { YouTube.createPlaylist(title) }.getOrNull() }
                        busy = false
                        if (id == null) context.say("YouTube did not create it. Try again in a moment.") else add(id, title)
                    }
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { naming = false }) { Text("Cancel") } },
        )
    }
}

/**
 * The download button for a whole album or playlist. Download asks first when it is more than a
 * handful of songs; while it works the button is a progress ring with a stop square, and tapping it
 * offers to stop; once everything is on the phone it offers to remove them. Nothing here needs a
 * trip to Library, Downloads.
 */
@Composable
fun CollectionDownloadButton(songs: List<Track>, title: String, modifier: Modifier = Modifier, stillLoading: Boolean = false) {
    val context = LocalContext.current
    val done = Downloads.done.collectAsState().value.keys
    val activeMap = Downloads.active.collectAsState().value
    val state = com.lyrenne.android.download.DownloadRules.collectionState(songs.map { it.id }, done, Downloads.working(activeMap), Downloads.failed(activeMap))
    var ask by remember { mutableStateOf<String?>(null) }
    val ids = songs.map { it.id }
    val queued = Downloads.working(activeMap)
    val left = songs.count { it.id !in done && it.id !in queued }
    IconButton(
        onClick = {
            when {
                state is com.lyrenne.android.download.CollectionDownload.Working -> ask = "stop"
                state is com.lyrenne.android.download.CollectionDownload.All -> ask = "remove"
                state is com.lyrenne.android.download.CollectionDownload.Failed -> ask = "failed"
                stillLoading -> context.say("Still loading the whole list, one moment")
                left == 0 -> Unit
                left >= CONFIRM_FROM -> ask = "download"
                else -> { Downloads.enqueue(songs); context.say("Downloading $left ${if (left == 1) "song" else "songs"}") }
            }
        },
        modifier = modifier.size(48.dp),
    ) {
        when (state) {
            is com.lyrenne.android.download.CollectionDownload.All -> Icon(Icons.Rounded.DownloadDone, "Downloaded. Tap to remove", tint = MaterialTheme.colorScheme.primary)
            is com.lyrenne.android.download.CollectionDownload.Working -> Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    progress = { state.doneShare.coerceAtLeast(0.04f) }, modifier = Modifier.size(28.dp),
                    color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest, strokeWidth = 2.5.dp,
                )
                Icon(Icons.Rounded.Stop, "Downloading. Tap to stop", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
            }
            is com.lyrenne.android.download.CollectionDownload.Failed -> Icon(Icons.Rounded.SyncProblem, "Some did not download. Tap to retry", tint = MaterialTheme.colorScheme.error)
            else -> Icon(Icons.Rounded.Download, "Download all", tint = MaterialTheme.colorScheme.onSurface)
        }
    }
    when (ask) {
        "download" -> AlertDialog(
            onDismissRequest = { ask = null },
            title = { Text("Download $left songs?") },
            text = { Text("From $title. They download two at a time while you keep listening. Tap the download button again to stop.") },
            confirmButton = { TextButton(onClick = { ask = null; Downloads.enqueue(songs) }) { Text("Download") } },
            dismissButton = { TextButton(onClick = { ask = null }) { Text("Cancel") } },
        )
        "stop" -> AlertDialog(
            onDismissRequest = { ask = null },
            title = { Text("Stop downloading?") },
            text = { Text("${songs.size - left} of ${songs.size} from $title are on the phone and stay there. The rest stop now.") },
            confirmButton = { TextButton(onClick = { ask = null; Downloads.cancel(ids) }) { Text("Stop") } },
            dismissButton = { TextButton(onClick = { ask = null }) { Text("Keep going") } },
        )
        "failed" -> AlertDialog(
            onDismissRequest = { ask = null },
            title = { Text("${(state as? com.lyrenne.android.download.CollectionDownload.Failed)?.count ?: 0} did not download") },
            text = { Text("YouTube refused them or the connection dropped. Try them again, or forget about them.") },
            confirmButton = { TextButton(onClick = { ask = null; Downloads.retry(ids) }) { Text("Retry") } },
            dismissButton = { TextButton(onClick = { ask = null; Downloads.cancel(ids.filter { it !in done }) }) { Text("Forget them") } },
        )
        "remove" -> AlertDialog(
            onDismissRequest = { ask = null },
            title = { Text("Remove these downloads?") },
            text = { Text("The ${songs.size} songs from $title leave the phone and play from YouTube again.") },
            confirmButton = { TextButton(onClick = { ask = null; Downloads.delete(ids) }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { ask = null }) { Text("Keep") } },
        )
    }
}

/** Downloading this many songs or more asks first. */
private const val CONFIRM_FROM = 10

/** The ⋮ at the end of a row. */
@Composable
fun MoreButton(description: String = "More", onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(Icons.Rounded.MoreVert, description, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A small round gold mark: "on this phone". */
@Composable
fun DownloadedMark() {
    Box(Modifier.size(14.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.DownloadDone, "Downloaded", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(10.dp))
    }
}
