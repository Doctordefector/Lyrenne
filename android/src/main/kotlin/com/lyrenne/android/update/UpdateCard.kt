package com.lyrenne.android.update

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.lyrenne.android.ui.components.glass
import com.lyrenne.android.ui.theme.LyrenneTokens

/** The Updates card in Settings: check, download with progress, install. */
@Composable
fun UpdateCard() {
    val context = LocalContext.current
    val state by Updater.state.collectAsState()
    Column(
        Modifier.padding(horizontal = LyrenneTokens.gutter).padding(bottom = 12.dp).fillMaxWidth()
            .clip(RoundedCornerShape(LyrenneTokens.radiusDock)).background(MaterialTheme.colorScheme.surfaceContainer.glass())
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.SystemUpdate, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text("Updates", style = MaterialTheme.typography.titleMedium)
                Text(
                    when (val s = state) {
                        UpdateState.Idle -> "Lyrenne checks GitHub for new versions"
                        UpdateState.Checking -> "Checking..."
                        UpdateState.UpToDate -> "You have the latest version"
                        is UpdateState.Available -> "Version ${s.version} is out"
                        is UpdateState.Downloading -> "Downloading ${s.version}... ${s.percent}%"
                        is UpdateState.Ready -> "Version ${s.version} is ready to install"
                        is UpdateState.Failed -> s.message
                    },
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val (label, action) = when (state) {
                is UpdateState.Available -> "Download" to { Updater.download(context) }
                is UpdateState.Ready -> "Install" to { Updater.install(context) }
                UpdateState.Checking, is UpdateState.Downloading -> null to {}
                is UpdateState.Failed -> if ((state as UpdateState.Failed).retry != null) "Try again" to { Updater.download(context) } else "Check" to { Updater.check() }
                else -> "Check" to { Updater.check() }
            }
            if (label != null) {
                val primary = state is UpdateState.Available || state is UpdateState.Ready
                Text(
                    label, style = MaterialTheme.typography.labelLarge,
                    color = if (primary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.clip(CircleShape)
                        .background(if (primary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest)
                        .clickable(onClick = action).padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }
        (state as? UpdateState.Downloading)?.let {
            Spacer(Modifier.width(8.dp))
            LinearProgressIndicator(progress = { it.percent / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        }
        (state as? UpdateState.Available)?.notes?.takeIf { it.isNotBlank() }?.let {
            Text(it.take(400), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
        }
    }
}
