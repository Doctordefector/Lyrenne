package com.lyrenne.android.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.playback.SleepTimer
import com.lyrenne.android.ui.components.Pill
import com.lyrenne.android.ui.theme.LyrenneTokens
import kotlinx.coroutines.delay

/** What the sleep timer says: "Stops in 12 min", "Stops after this song", or null when off. */
fun sleepLabel(timer: SleepTimer?, nowMs: Long): String? = when {
    timer == null -> null
    timer.endOfSong -> "Stops after this song"
    timer.endsAtMs != null -> {
        val minutes = ((timer.endsAtMs - nowMs + 59_999) / 60_000).coerceAtLeast(1)
        if (minutes >= 60) "Stops in ${minutes / 60} h ${minutes % 60} min" else "Stops in $minutes min"
    }
    else -> null
}

val SleepChoices = listOf(15, 30, 45, 60, 90)
val SpeedChoices = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

fun speedLabel(s: Float): String = (if (s == s.toInt().toFloat()) "${s.toInt()}" else "$s").removeSuffix(".0") + "x"

/** The player's ⋮: sleep timer, speed, the queue, and the song's own menu. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PlayerMenuSheet(speed: Float, onDismiss: () -> Unit, onQueue: () -> Unit, onSongMenu: () -> Unit) {
    val timer by PlayerHub.sleep.collectAsState()
    var clock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(timer) { while (true) { clock = System.currentTimeMillis(); delay(15_000) } }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            Heading(Icons.Rounded.Bedtime, "Sleep timer", sleepLabel(timer, clock))
            FlowRow(
                Modifier.padding(horizontal = LyrenneTokens.gutter),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SleepChoices.forEach { m -> Pill(if (m >= 60) "${m / 60} h${if (m % 60 > 0) " ${m % 60}" else ""}" else "$m min", false) { PlayerHub.sleepIn(m); onDismiss() } }
                Pill("End of song", timer?.endOfSong == true) { PlayerHub.sleepAtEndOfSong(); onDismiss() }
                if (timer != null) Pill("Off", false) { PlayerHub.cancelSleep() }
            }
            Spacer(Modifier.height(20.dp))
            Heading(Icons.Rounded.Speed, "Speed", speedLabel(speed))
            FlowRow(
                Modifier.padding(horizontal = LyrenneTokens.gutter),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SpeedChoices.forEach { s -> Pill(speedLabel(s), kotlin.math.abs(speed - s) < 0.01f) { PlayerHub.setSpeed(s) } }
            }
            Spacer(Modifier.height(16.dp))
            Action(Icons.Rounded.QueueMusic, "Queue") { onDismiss(); onQueue() }
            Action(Icons.Rounded.MoreHoriz, "Song options") { onDismiss(); onSongMenu() }
        }
    }
}

@Composable
private fun Heading(icon: ImageVector, title: String, value: String?) {
    Row(Modifier.fillMaxWidth().padding(horizontal = LyrenneTokens.gutter, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        if (value != null) Text(value, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun Action(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClick = onClick).padding(horizontal = LyrenneTokens.gutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(20.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}
