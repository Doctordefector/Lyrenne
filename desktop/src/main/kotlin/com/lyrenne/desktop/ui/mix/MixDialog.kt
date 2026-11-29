package com.lyrenne.desktop.ui.mix

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.compose.ui.unit.dp
import com.lyrenne.desktop.auth.AuthManager
import com.lyrenne.desktop.mix.Mix
import com.lyrenne.desktop.mix.MixBlend
import com.lyrenne.desktop.mix.MixMaker
import com.lyrenne.desktop.playback.DesktopPlayer
import com.lyrenne.desktop.playback.SongInfo
import com.lyrenne.desktop.settings.PreferencesManager
import com.lyrenne.desktop.ui.components.PillTab
import com.lyrenne.desktop.ui.components.PrimaryAction
import com.lyrenne.desktop.ui.components.TrackRow
import com.lyrenne.desktop.ui.components.select
import kotlinx.coroutines.launch

/** The last mix and blend, so reopening the dialog shows what is playing and it can still be saved. */
private object MixSession {
    var blend = MixBlend.BALANCED
    var outcome: MixMaker.Outcome? = null
    var saved: MixMaker.Saved? = null
}

/**
 * Mix: a fresh queue on demand, part songs the listener knows and has not heard lately, part
 * songs they have never played. One choice (how much is new), then Play, Another or Save.
 *
 * [onPlay] belongs to the caller because playing outlives this dialog: started from the dialog's
 * own scope, closing it would cancel the stream lookup.
 */
@Composable
fun MixDialog(player: DesktopPlayer, onPlay: (songs: List<SongInfo>, startIndex: Int) -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var blend by remember { mutableStateOf(MixSession.blend) }
    var outcome by remember { mutableStateOf(MixSession.outcome) }
    var saved by remember { mutableStateOf(MixSession.saved) }
    var building by remember { mutableStateOf(false) }
    var savingCount by remember { mutableStateOf<Int?>(null) }
    val prefs by PreferencesManager.preferences.collectAsState()
    val auth by AuthManager.authState.collectAsState()
    // Decided once, when the dialog opens: the row must not vanish under the pointer that flips it.
    val offerReporting = remember { auth.isLoggedIn && !prefs.reportPlaysToYouTube }
    val playingId by player.select { it.currentSong?.id }
    val mix: Mix? = (outcome as? MixMaker.Outcome.Ready)?.mix

    fun make() {
        building = true
        saved = null
        MixSession.saved = null
        MixSession.blend = blend
        scope.launch {
            outcome = MixMaker.make(blend)
            MixSession.outcome = outcome
            building = false
        }
    }

    AlertDialog(
        // A save in flight is finished, not abandoned half way up to YouTube
        onDismissRequest = { if (savingCount == null) onDismiss() },
        title = { Text("Mix") },
        text = {
            Column(Modifier.width(460.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MixBlend.entries.forEach { b ->
                        PillTab(b.label, selected = blend == b, onClick = { blend = b })
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(blend.hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

                when {
                    building -> {
                        Spacer(Modifier.height(20.dp))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        Text("Picking songs", style = MaterialTheme.typography.bodySmall)
                    }
                    mix != null -> {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "${mix.songs.size} songs, ${mix.newCount} of them new to you",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Spacer(Modifier.height(4.dp))
                        LazyColumn(Modifier.heightIn(max = 320.dp)) {
                            itemsIndexed(mix.songs) { index, song ->
                                TrackRow(
                                    song = song,
                                    player = player,
                                    isPlaying = playingId == song.id,
                                    subtitle = if (song.suggested) "New · ${song.artist}" else song.artist,
                                    onClick = { onPlay(mix.songs, index); onDismiss() }
                                )
                            }
                        }
                        val done = saved
                        val count = savingCount
                        if (count != null) {
                            Spacer(Modifier.height(8.dp))
                            Text("Saving, $count of ${mix.songs.size}", style = MaterialTheme.typography.bodySmall)
                        } else if (done != null) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Saved as \"${done.name}\"" +
                                    (if (done.onYouTube) " on YouTube, so it is on your other devices too" else " on this computer") +
                                    (if (done.failures > 0) ". ${done.failures} songs did not reach YouTube" else ""),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    outcome is MixMaker.Outcome.Failed -> {
                        Spacer(Modifier.height(16.dp))
                        Text(
                            (outcome as MixMaker.Outcome.Failed).message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }

                if (offerReporting) {
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Count plays on YouTube", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Songs you finish here join your YouTube Music history, so mixes learn from this computer as well as your phone",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = prefs.reportPlaysToYouTube,
                            onCheckedChange = { PreferencesManager.setReportPlaysToYouTube(it) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (mix != null && !building) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = ::make, enabled = savingCount == null) { Text("Another") }
                    TextButton(
                        enabled = saved == null && savingCount == null,
                        onClick = {
                            savingCount = 0
                            scope.launch {
                                val result = MixMaker.save(mix, MixMaker.defaultName()) { savingCount = it }
                                saved = result
                                MixSession.saved = result
                                savingCount = null
                            }
                        }
                    ) { Text(if (saved != null) "Saved" else "Save as playlist") }
                    PrimaryAction("Play", Icons.Default.PlayArrow, onClick = { onPlay(mix.songs, 0); onDismiss() })
                }
            } else {
                PrimaryAction("Make a mix", Icons.Default.AutoAwesome, onClick = ::make, enabled = !building)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = savingCount == null) { Text("Close") }
        }
    )
}
