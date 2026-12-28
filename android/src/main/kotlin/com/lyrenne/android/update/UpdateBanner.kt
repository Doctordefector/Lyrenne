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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.SystemUpdate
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.lyrenne.android.settings.Prefs
import com.lyrenne.android.ui.components.glass
import com.lyrenne.android.ui.theme.LyrenneTokens

/**
 * An update on Home, for everyone who never opens Settings. Nothing at all unless there is one: a
 * failed check stays in Settings. The cross puts it off for a few days ([Updater.isSnoozed]).
 */
@Composable
fun UpdateBanner() {
    val context = LocalContext.current
    val state by Updater.state.collectAsState()
    val snoozed by Prefs.updateSnoozed.flow.collectAsState()
    val s = state
    val offered = s as? UpdateState.Available ?: (s as? UpdateState.Failed)?.retry
    if (offered != null && Updater.isSnoozed(snoozed, offered.version)) return
    val text = when {
        s is UpdateState.Downloading -> "Downloading ${s.version}... ${s.percent}%"
        s is UpdateState.Ready -> "Version ${s.version} is ready to install"
        s is UpdateState.Failed && offered != null -> s.message
        offered != null -> "Version ${offered.version} is out"
        else -> return
    }
    Column(
        Modifier.padding(horizontal = LyrenneTokens.gutter).padding(bottom = 16.dp).fillMaxWidth()
            .clip(RoundedCornerShape(LyrenneTokens.radiusDock)).background(MaterialTheme.colorScheme.surfaceContainer.glass())
            .padding(start = 16.dp, end = if (offered != null) 4.dp else 16.dp, top = 12.dp, bottom = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.SystemUpdate, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text("Update Lyrenne", style = MaterialTheme.typography.titleMedium)
                Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (s !is UpdateState.Downloading) {
                Text(
                    if (s is UpdateState.Ready) "Install" else if (s is UpdateState.Failed) "Try again" else "Update",
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.primary)
                        .clickable { if (s is UpdateState.Ready) Updater.install(context) else Updater.download(context) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
            if (offered != null) {
                IconButton(onClick = { Prefs.updateSnoozed.set(Updater.snooze(offered.version)) }) {
                    Icon(Icons.Rounded.Close, "Later", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (s is UpdateState.Downloading) {
            LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        }
    }
}
