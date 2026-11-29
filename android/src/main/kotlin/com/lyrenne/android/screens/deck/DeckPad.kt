package com.lyrenne.android.screens.deck

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lyrenne.android.hardware.DeviceProfile
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.playback.PlayerHub

/**
 * The control pad: huge previous / play-pause / next, seek ten seconds either way, and Lyrenne's
 * own volume. Sized from the space it gets, so the same page fills a 3.9" Thor panel and a 4.5"
 * Retroid one, and never drops a target under [MinTouch].
 */
@Composable
internal fun DeckPad(now: NowPlaying, modifier: Modifier = Modifier) {
    val device by DeviceProfile.current.collectAsState()
    BoxWithConstraints(modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        val play = minOf(maxWidth / 3.4f, maxHeight * 0.36f).coerceIn(72.dp, 132.dp)
        val skip = (play * 0.78f).coerceAtLeast(MinTouch)
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceEvenly,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PadButton(Icons.Rounded.SkipPrevious, "Previous", skip) { PlayerHub.previous() }
                PadButton(
                    if (now.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    if (now.isPlaying) "Pause" else "Play",
                    play,
                    filled = true,
                ) { PlayerHub.togglePlay() }
                PadButton(Icons.Rounded.SkipNext, "Next", skip) { PlayerHub.next() }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SeekButton(Icons.Rounded.Replay10, "10 s back", Modifier.weight(1f)) { PlayerHub.seekBy(-10_000) }
                SeekButton(Icons.Rounded.Forward10, "10 s on", Modifier.weight(1f)) { PlayerHub.seekBy(10_000) }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                VolumeRow(now.volume)
                if (device.separateExtraScreenVolume) {
                    Text(
                        "Bottom-screen volume is separate on the Thor",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun PadButton(icon: ImageVector, label: String, size: Dp, filled: Boolean = false, onClick: () -> Unit) {
    val modifier = Modifier.size(size)
    val content: @Composable () -> Unit = { Icon(icon, label, Modifier.size(size * 0.5f)) }
    if (filled) FilledIconButton(onClick, modifier, shape = CircleShape, content = content)
    else FilledTonalIconButton(onClick, modifier, shape = CircleShape, content = content)
}

@Composable
private fun SeekButton(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    FilledTonalButton(onClick, modifier.height(MinTouch)) {
        Icon(icon, null, Modifier.size(24.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

/** Steps of a tenth on the end buttons, any value on the slider. */
@Composable
private fun VolumeRow(volume: Float) {
    Row(Modifier.fillMaxWidth().height(MinTouch), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { PlayerHub.setVolume(volume - 0.1f) }, modifier = Modifier.size(MinTouch)) {
            Icon(Icons.AutoMirrored.Rounded.VolumeDown, "Volume down")
        }
        Slider(
            value = volume,
            onValueChange = { PlayerHub.setVolume(it) },
            modifier = Modifier.weight(1f).height(MinTouch),
        )
        IconButton(onClick = { PlayerHub.setVolume(volume + 0.1f) }, modifier = Modifier.size(MinTouch)) {
            Icon(Icons.AutoMirrored.Rounded.VolumeUp, "Volume up")
        }
    }
}
