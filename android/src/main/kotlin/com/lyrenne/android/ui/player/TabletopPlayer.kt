package com.lyrenne.android.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lyrenne.android.hardware.Posture
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.ui.components.Art
import com.lyrenne.android.ui.theme.LyrenneText

private val Lit = Color(0xFFECE8E2)

/**
 * Now Playing on a device half folded on a table: the lyrics stand up above the hinge to be read
 * from a distance, the controls lie flat below it under the hand, and nothing is drawn across the
 * fold. The queue takes the lyrics' place, so the controls never move.
 */
@Composable
fun TabletopPlayer(now: NowPlaying, hinge: Posture.Tabletop, queueOpen: Boolean, onQueue: (Boolean) -> Unit, onMenu: () -> Unit, onClose: () -> Unit) {
    val density = LocalDensity.current
    val top = with(density) { hinge.hingeTopPx.toDp() }
    val gap = with(density) { (hinge.hingeBottomPx - hinge.hingeTopPx).toDp() }
    Column(Modifier.fillMaxSize()) {
        Box(
            // The bottom inset belongs to the other half
            Modifier.fillMaxWidth().height(top).consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
        ) {
            if (queueOpen) QueueScreen(now, onClose = { onQueue(false) })
            else LyricsList(now, LyrenneText.lyricsPhone, Modifier.fillMaxSize().safeDrawingPadding().padding(bottom = 8.dp))
        }
        Spacer(Modifier.height(gap))
        Column(
            Modifier.weight(1f).fillMaxWidth().consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)).safeDrawingPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Rounded.KeyboardArrowDown, "Close", tint = Lit, modifier = Modifier.size(32.dp)) }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { onQueue(!queueOpen) }) {
                    Icon(Icons.Rounded.QueueMusic, if (queueOpen) "Back to lyrics" else "Queue", tint = if (queueOpen) MaterialTheme.colorScheme.primary else Lit)
                }
                IconButton(onClick = onMenu) { Icon(Icons.Rounded.MoreVert, "More", tint = Lit) }
            }
            Column(
                // Scrolls only where half a small flip phone is too short for it all
                Modifier.weight(1f).widthIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Art(now.track?.artUrl, Modifier.size(64.dp))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(now.track?.title ?: "Nothing playing", style = LyrenneText.playerTitle, color = Lit, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(now.track?.artist.orEmpty(), style = MaterialTheme.typography.titleMedium, color = Lit.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    now.track?.let { LikeButton(it.id) }
                }
                now.error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, maxLines = 2, modifier = Modifier.padding(top = 4.dp))
                }
                Spacer(Modifier.height(12.dp))
                SeekBar(now)
                Spacer(Modifier.height(8.dp))
                Transport(now, big = true)
            }
        }
    }
}
