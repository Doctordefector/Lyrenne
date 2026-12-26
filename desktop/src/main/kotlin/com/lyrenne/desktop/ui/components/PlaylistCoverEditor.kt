package com.lyrenne.desktop.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.HideImage
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.lyrenne.desktop.art.CoverCrop
import com.lyrenne.desktop.art.CoverPicture
import com.lyrenne.desktop.db.Playlist
import com.lyrenne.desktop.sync.PlaylistCovers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage

/** Picks a picture and shows the crop window. One per screen, see [rememberPlaylistCoverEditor]. */
class PlaylistCoverEditor internal constructor(private val scope: CoroutineScope) {
    internal var editing by mutableStateOf<Pair<Playlist, SkiaImage>?>(null)
    internal var problem by mutableStateOf<String?>(null)

    fun choose(playlist: Playlist) {
        val file = NativeFileDialog.openAny("Choose a cover for ${playlist.name}", *CoverPicture.EXTENSIONS) ?: return
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { CoverPicture.read(file) } }
                .onSuccess { editing = playlist to it }
                .onFailure { problem = it.message ?: "Lyrenne can't read that picture." }
        }
    }
}

@Composable
fun rememberPlaylistCoverEditor(): PlaylistCoverEditor {
    val scope = rememberCoroutineScope()
    val editor = remember { PlaylistCoverEditor(scope) }
    editor.editing?.let { (playlist, picture) ->
        CoverCropDialog(
            picture,
            onSave = { jpeg -> editor.editing = null; PlaylistCovers.set(playlist, jpeg) },
            onDismiss = { editor.editing = null }
        )
    }
    editor.problem?.let { message ->
        AlertDialog(
            onDismissRequest = { editor.problem = null },
            title = { Text("Can't use that picture") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { editor.problem = null }) { Text("OK") } }
        )
    }
    return editor
}

/** Change cover and Remove cover, for a playlist's menu. Nothing when the playlist isn't the user's. */
@Composable
fun PlaylistCoverMenuItems(playlist: Playlist, editor: PlaylistCoverEditor, close: () -> Unit) {
    if (!PlaylistCovers.canEdit(playlist)) return
    val busy = PlaylistCovers.status.collectAsState().value[playlist.id]?.busy == true
    DropdownMenuItem(
        text = { Text("Change cover") },
        leadingIcon = { Icon(Icons.Default.Image, null) },
        enabled = !busy,
        onClick = { close(); editor.choose(playlist) }
    )
    if (PlaylistCovers.isCustom(playlist.thumbnailUrl)) {
        DropdownMenuItem(
            text = { Text("Remove cover") },
            leadingIcon = { Icon(Icons.Default.HideImage, null) },
            enabled = !busy,
            onClick = { close(); PlaylistCovers.remove(playlist) }
        )
    }
}

/** One line under a playlist's header while its cover is on the way, or when that failed. */
@Composable
fun PlaylistCoverStatus(playlistId: String) {
    val status = PlaylistCovers.status.collectAsState().value[playlistId] ?: return
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (status.busy) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
        }
        Text(
            status.error ?: "Saving the cover",
            style = MaterialTheme.typography.bodySmall,
            color = if (status.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** The square cut: drag to move, wheel or slider to zoom. What the square shows is what is saved. */
@Composable
fun CoverCropDialog(picture: SkiaImage, onSave: (ByteArray) -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val bitmap = remember(picture) { picture.toComposeImageBitmap() }
    var crop by remember(picture) { mutableStateOf(CoverCrop()) }
    var saving by remember { mutableStateOf(false) }
    val zoom = { to: Float -> crop = crop.zoomed(to, picture.width, picture.height) }
    val zoomWheel = Modifier.wheelStep({ crop.zoom }, 0.15f, 1f..CoverCrop.MAX_ZOOM, onChange = zoom)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Playlist cover") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Canvas(
                    Modifier.size(300.dp).clip(RoundedCornerShape(8.dp)).then(zoomWheel)
                        .pointerInput(picture) {
                            detectDragGestures { change, drag ->
                                change.consume()
                                crop = crop.panned(drag.x, drag.y, size.width.toFloat(), picture.width, picture.height)
                            }
                        }
                ) {
                    val scale = size.width / crop.side(picture.width, picture.height)
                    withTransform({
                        scale(scale, scale, androidx.compose.ui.geometry.Offset.Zero)
                        translate(-crop.left(picture.width, picture.height), -crop.top(picture.width, picture.height))
                    }) {
                        drawImage(bitmap, filterQuality = FilterQuality.Medium)
                    }
                }
                Row(Modifier.width(300.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.ZoomIn, "Zoom", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(12.dp))
                    Slider(crop.zoom, zoom, Modifier.weight(1f).then(zoomWheel), valueRange = 1f..CoverCrop.MAX_ZOOM)
                }
                Text(
                    "Drag the picture to move it",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !saving,
                onClick = {
                    saving = true
                    scope.launch { onSave(withContext(Dispatchers.Default) { CoverPicture.encode(picture, crop) }) }
                }
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
