package com.lyrenne.android.ui.components

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.HideImage
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.lyrenne.android.art.CoverCrop
import com.lyrenne.android.art.CoverPicture
import com.lyrenne.android.library.PlaylistCovers
import com.lyrenne.android.ui.theme.LyrenneTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The picture being cut. Outside the page, because turning the phone builds the page anew. */
private class CoverDraft(val id: String, val picture: Bitmap) {
    var crop by mutableStateOf(CoverCrop())
}

private var draft by mutableStateOf<CoverDraft?>(null)

/** The ⋮ of one of the listener's own playlists: change its cover, or go back to the one made from its songs. */
@Composable
fun PlaylistCoverMenu(id: String, artUrl: String?) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val busy = id in PlaylistCovers.busy.collectAsState().value
    var open by remember { mutableStateOf(false) }
    fun say(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    // The system's own picker: it hands over the one picture chosen, so no storage permission
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            withContext(Dispatchers.IO) { runCatching { CoverPicture.read(context.contentResolver, uri) } }
                .onSuccess { draft = CoverDraft(id, it) }
                .onFailure { say("Lyrenne can't read that picture. Try another one.") }
        }
    }
    Box {
        IconButton(onClick = { open = true }, enabled = !busy, modifier = Modifier.size(48.dp)) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp).semantics { contentDescription = "Saving the cover" }, strokeWidth = 2.dp)
            else Icon(Icons.Rounded.MoreVert, "Playlist options", tint = MaterialTheme.colorScheme.onSurface)
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Change cover") }, leadingIcon = { Icon(Icons.Rounded.Image, null) },
                onClick = { open = false; pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            )
            if (PlaylistCovers.isCustom(artUrl)) DropdownMenuItem(
                text = { Text("Remove cover") }, leadingIcon = { Icon(Icons.Rounded.HideImage, null) },
                onClick = {
                    open = false
                    PlaylistCovers.remove(id) { ok -> say(if (ok) "Cover removed" else "YouTube did not take that. Try again in a moment.") }
                },
            )
        }
    }
    draft?.takeIf { it.id == id }?.let { d ->
        CoverCropDialog(
            d, onDismiss = { draft = null },
            onSave = { jpeg ->
                draft = null
                PlaylistCovers.set(id, jpeg) { ok -> say(if (ok) "Cover changed" else "YouTube did not take that cover. Try again in a moment.") }
            },
        )
    }
}

/** The square cut: drag to move, pinch or slide to zoom. What the square shows is what is saved. */
@Composable
private fun CoverCropDialog(draft: CoverDraft, onSave: (ByteArray) -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val picture = draft.picture
    val image = remember(picture) { picture.asImageBitmap() }
    val w = picture.width
    val h = picture.height
    var saving by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Playlist cover") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Capped so the slider and buttons still fit beside it on a landscape handheld
                Canvas(
                    Modifier.weight(1f, fill = false).widthIn(max = 320.dp).aspectRatio(1f).clip(RoundedCornerShape(LyrenneTokens.radiusSmall))
                        .pointerInput(picture) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                draft.crop = draft.crop.zoomed(draft.crop.zoom * zoom, w, h).panned(pan.x, pan.y, size.width.toFloat(), w, h)
                            }
                        }
                ) {
                    val scale = size.width / draft.crop.side(w, h)
                    withTransform({
                        scale(scale, scale, Offset.Zero)
                        translate(-draft.crop.left(w, h), -draft.crop.top(w, h))
                    }) { drawImage(image, filterQuality = FilterQuality.Medium) }
                }
                Slider(
                    draft.crop.zoom, { draft.crop = draft.crop.zoomed(it, w, h) }, valueRange = 1f..CoverCrop.MAX_ZOOM,
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Zoom" },
                )
                Text("Drag to move, pinch to zoom", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(enabled = !saving, onClick = {
                saving = true
                scope.launch { onSave(withContext(Dispatchers.Default) { CoverPicture.encode(picture, draft.crop) }) }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
