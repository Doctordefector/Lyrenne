package com.lyrenne.android.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lyrenne.android.BuildConfig
import com.lyrenne.android.R
import com.lyrenne.android.glyph.GlyphShow
import com.lyrenne.android.hardware.DeviceProfile
import com.lyrenne.android.lyrics.LyricsRepository
import com.lyrenne.android.settings.Prefs
import com.lyrenne.android.ui.components.Art
import com.lyrenne.android.ui.components.glass
import com.lyrenne.android.ui.theme.LyrenneTokens
import com.lyrenne.android.update.UpdateCard
import com.lyrenne.desktop.lyrics.LyricsSource
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.AccountInfo

/**
 * Everything adjustable, one scrolling page of cards. Sections a device cannot use (Glyphs on a
 * phone without them, the second screen with only one display) are left out rather than greyed.
 */
@Composable
fun SettingsScreen(
    signedIn: Boolean,
    onBack: () -> Unit,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onEqualizer: () -> Unit,
    onMix: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val device by DeviceProfile.current.collectAsState()
    var account by remember { mutableStateOf<AccountInfo?>(null) }
    var confirmSignOut by remember { mutableStateOf(false) }
    var confirmDeleteDownloads by remember { mutableStateOf(false) }
    LaunchedEffect(signedIn) { account = if (signedIn) YouTube.accountInfo().getOrNull() else null }

    val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) Prefs.liveLyrics.set(true)
    }

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(bottom = 160.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                Text("Settings", style = MaterialTheme.typography.headlineLarge)
            }
        }

        item {
            Card {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Art(account?.thumbnailUrl, Modifier.size(56.dp), CircleShape)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (signedIn) account?.name ?: "Signed in" else "Not signed in",
                            style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            if (signedIn) account?.email ?: account?.channelHandle ?: "YouTube Music" else "Sign in to play everything and bring your library",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                        )
                    }
                    com.lyrenne.android.ui.components.LyrenneButton(
                        if (signedIn) "Sign out" else "Sign in",
                        onClick = { if (signedIn) confirmSignOut = true else onSignIn() },
                        primary = !signedIn, compact = true,
                    )
                }
            }
        }

        item { Group("Sound") }
        item {
            Card {
                LinkRow(Icons.Rounded.Equalizer, "Equalizer", "Shape the sound with presets or your own curve", onEqualizer)
                LinkRow(Icons.Rounded.AutoAwesome, "Mix", "A fresh queue of songs you love and songs you will", onMix)
            }
        }

        item { Group("Playback") }
        item {
            Card {
                val autoplay by Prefs.autoplay.flow.collectAsState()
                SwitchRow(Icons.Rounded.AllInclusive, "Autoplay", "When your playlist or queue runs out, keep going with similar songs", checked = autoplay) {
                    com.lyrenne.android.playback.PlayerHub.setAutoplay(it)
                }
                val slot by Prefs.cardSlot.flow.collectAsState()
                val slots = com.lyrenne.android.ui.player.CardSlot.entries
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text("Player card button", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "The fourth button on the player above the tabs. Long press the card to change it there too",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    com.lyrenne.android.ui.components.Segmented(
                        slots.map { it.label }, slots.indexOf(com.lyrenne.android.ui.player.CardSlot.current(slot)),
                        onSelect = { Prefs.cardSlot.set(slots[it].name) },
                    )
                }
            }
        }

        item { Group("Downloads") }
        item {
            Card {
                val done by com.lyrenne.android.download.Downloads.done.collectAsState()
                val bytes = done.values.sumOf { it.bytes }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.DownloadForOffline, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text("On this phone", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (done.isEmpty()) "Nothing downloaded" else "${done.size} songs, ${com.lyrenne.android.download.DownloadRules.size(bytes)}. Removed with the app",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (done.isNotEmpty()) com.lyrenne.android.ui.components.LyrenneButton("Delete all", { confirmDeleteDownloads = true }, compact = true)
                }
            }
        }

        item { Group("Privacy") }
        item {
            Card {
                val paused by Prefs.pauseSearchHistory.flow.collectAsState()
                SwitchRow(Icons.Rounded.History, "Pause search history", "Searches are not remembered on this phone", checked = paused) { Prefs.pauseSearchHistory.set(it) }
                val history by Prefs.searchHistory.flow.collectAsState()
                if (history.isNotBlank()) LinkRow(Icons.Rounded.DeleteSweep, "Clear search history", "Forget recent searches") { com.lyrenne.android.library.SearchHistory.clear() }
            }
        }

        item { Group("Lyrics") }
        item {
            Card {
                val live by Prefs.liveLyrics.flow.collectAsState()
                SwitchRow(
                    Icons.Rounded.Notifications, "Lyrics on the lock screen",
                    if (Build.VERSION.SDK_INT >= 36) "The line being sung as a live notification" else "Needs Android 16",
                    checked = live, enabled = Build.VERSION.SDK_INT >= 36,
                ) { on ->
                    if (on && Build.VERSION.SDK_INT >= 33) notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else Prefs.liveLyrics.set(on)
                }
                val bar by Prefs.statusBarLyrics.flow.collectAsState()
                SwitchRow(Icons.Rounded.Lyrics, "Status bar lyrics", "For rooted phones with the Lyricon module", checked = bar) { Prefs.statusBarLyrics.set(it) }
                val roman by Prefs.lyricsRomanize.flow.collectAsState()
                SwitchRow(Icons.Rounded.Translate, "Romanized lyrics", "A Latin reading under lines in Korean, Russian, Greek, Chinese and more", checked = roman) { Prefs.lyricsRomanize.set(it) }
                val off by Prefs.lyricsSourcesOff.flow.collectAsState()
                LyricsSources(LyricsRepository.sourcesOn(off))
            }
        }

        if (device.isDualScreenHandheld || device.extraDisplays.isNotEmpty()) {
            item { Group("Second screen") }
            item {
                Card {
                    val auto by Prefs.deckAutoOpen.flow.collectAsState()
                    SwitchRow(Icons.Rounded.Tv, "Open on the other screen by itself", "When music starts, put the deck on the second screen", checked = auto) { Prefs.deckAutoOpen.set(it) }
                }
            }
        }

        if (device.isNothing) {
            item { Group("Nothing Glyphs") }
            item {
                Card {
                    val glyphs by Prefs.glyphShow.flow.collectAsState()
                    SwitchRow(Icons.Rounded.Lightbulb, "Glyphs play along", "Two zones click with the drums, one glows while someone sings", checked = glyphs) { on ->
                        Prefs.glyphShow.set(on)
                        if (on) GlyphShow.start(context) else GlyphShow.stop()
                    }
                }
            }
        }

        item { Group("About") }
        item { UpdateCard() }
        item {
            Card {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_stat_lyrenne), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text("Lyrenne ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleMedium)
                        Text("Made by Andrei with love", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    if (confirmDeleteDownloads) {
        AlertDialog(
            onDismissRequest = { confirmDeleteDownloads = false },
            title = { Text("Delete all downloads?") },
            text = { Text("The songs leave this phone and play from YouTube again. They cannot be brought back without downloading them again.") },
            confirmButton = { TextButton(onClick = { confirmDeleteDownloads = false; com.lyrenne.android.download.Downloads.deleteAll() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDeleteDownloads = false }) { Text("Cancel") } },
        )
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("Sign out?") },
            text = { Text("Lyrenne forgets this account on this device. Your YouTube library stays as it is.") },
            confirmButton = { TextButton(onClick = { confirmSignOut = false; onSignOut() }) { Text("Sign out") } },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
        )
    }
}

/** Which sources are asked for lyrics, one chip each. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LyricsSources(on: List<LyricsSource>) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text("Lyrics sources", style = MaterialTheme.typography.titleMedium)
        Text(
            if (on.isEmpty()) "All off, so no lyrics are looked up"
            else "Lyrics that follow each word win, then each line, then plain text",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LyricsSource.entries.forEach { source ->
                val isOn = source in on
                FilterChip(
                    selected = isOn,
                    onClick = { LyricsRepository.setSource(source, !isOn) },
                    label = { Text(source.label) },
                    leadingIcon = if (isOn) {
                        { Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)) }
                    } else null,
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                )
            }
        }
    }
}

@Composable
private fun Group(title: String) {
    Text(
        title.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = LyrenneTokens.gutter + 4.dp, top = 24.dp, bottom = 8.dp),
    )
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier.padding(horizontal = LyrenneTokens.gutter).fillMaxWidth()
            .clip(RoundedCornerShape(LyrenneTokens.radiusDock)).background(MaterialTheme.colorScheme.surfaceContainer.glass()),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) { content() }
}

@Composable
private fun LinkRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SwitchRow(icon: ImageVector, title: String, subtitle: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) }.padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked, onCheckedChange = onChange, enabled = enabled,
            colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary, checkedThumbColor = MaterialTheme.colorScheme.onPrimary),
        )
    }
}
