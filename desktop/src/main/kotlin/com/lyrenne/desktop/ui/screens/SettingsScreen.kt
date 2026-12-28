package com.lyrenne.desktop.ui.screens

import com.lyrenne.desktop.ui.theme.glassTint
import com.lyrenne.desktop.ui.components.LyMenu
import com.lyrenne.desktop.ui.components.LyButton
import com.lyrenne.desktop.ui.components.LyOutlinedButton
import com.lyrenne.desktop.ui.components.Tip
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import com.lyrenne.desktop.ui.theme.selectedChipColors
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lyrenne.desktop.auth.AuthManager
import com.lyrenne.desktop.download.CarExport
import com.lyrenne.desktop.settings.AudioQuality
import com.lyrenne.desktop.integration.WindowsStartMenuShortcut
import com.lyrenne.desktop.settings.PreferencesManager
import com.lyrenne.desktop.settings.ThemeMode
import com.lyrenne.desktop.integration.LastFmManager
import com.lyrenne.desktop.media.suppressMediaKeys
import com.lyrenne.desktop.ui.components.AccountSwitcher
import com.lyrenne.desktop.ui.components.NativeFileDialog
import com.lyrenne.desktop.ui.components.wheelStep
import com.lyrenne.desktop.update.AutoUpdater
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.net.URI
import javax.swing.JFileChooser

/** Key of the Updates section header, so callers can deep-link straight to it. */
const val SETTINGS_SECTION_UPDATES = "section:Updates"

/** Text typed into the Settings filter; [SettingsItem] rows that do not match it hide. */
internal val LocalSettingsFilter = compositionLocalOf { "" }

@Composable
fun SettingsScreen(
    onLoginClick: () -> Unit = {},
    onRerunSetup: () -> Unit = {},
    scrollToSection: String? = null,
    onSectionScrolled: () -> Unit = {}
) {
    val authState by AuthManager.authState.collectAsState()
    val preferences by PreferencesManager.preferences.collectAsState()
    var showLogoutDialog by remember { mutableStateOf(false) }
    var showClearCacheDialog by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // Calculate cache size
    var cacheSize by remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) {
        cacheSize = PreferencesManager.getCacheUsage()
    }

    // Logout confirmation dialog
    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            icon = { Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null) },
            title = { Text("Sign Out") },
            text = {
                Text(
                    "Are you sure you want to sign out? You'll need to sign in again to access your " +
                        "library and playlists. Any other accounts you added stay available to switch to."
                )
            },
            confirmButton = {
                LyButton(
                    onClick = {
                        AuthManager.logout()
                        showLogoutDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text("Sign Out")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Clear cache dialog
    if (showClearCacheDialog) {
        AlertDialog(
            onDismissRequest = { showClearCacheDialog = false },
            icon = { Icon(Icons.Default.Delete, contentDescription = null) },
            title = { Text("Clear Cache") },
            text = { Text("This will delete ${formatBytes(cacheSize)} of cached data. Downloaded songs will not be affected.") },
            confirmButton = {
                LyButton(
                    onClick = {
                        scope.launch {
                            PreferencesManager.clearCache()
                            cacheSize = 0L
                        }
                        showClearCacheDialog = false
                    }
                ) {
                    Text("Clear")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearCacheDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    val listState = rememberLazyListState()

    /**
     * Jump to a section when something sent the user here to do one specific thing.
     *
     * Deliberately finds the target by key rather than by a hardcoded index. This list is 57
     * items and someone will eventually insert a section above Updates; an index constant would
     * break silently at that point and land people on the wrong setting. A LazyColumn only knows
     * about items it has composed, so the only way to locate an off-screen one is to walk toward
     * it, which is what this does. The guard bounds that walk in case the key is ever removed.
     */
    suspend fun scrollToKey(target: String) {
        // The walk only goes down, so a section above the one in view was never found and the
        // walk ran off the bottom (issue #27). Start from the top unless the target is in view.
        if (listState.layoutInfo.visibleItemsInfo.none { it.key == target }) listState.scrollToItem(0)
        var guard = 0
        while (guard++ < 80) {
            val visible = listState.layoutInfo.visibleItemsInfo
            val hit = visible.firstOrNull { it.key == target }
            if (hit != null) {
                listState.animateScrollToItem(hit.index)
                break
            }
            val last = visible.lastOrNull()?.index ?: break
            if (last >= listState.layoutInfo.totalItemsCount - 1) break
            listState.scrollToItem(last + 1)
        }
    }

    LaunchedEffect(scrollToSection) {
        val target = scrollToSection ?: return@LaunchedEffect
        scrollToKey(target)
        onSectionScrolled()
    }

    var filter by remember { mutableStateOf("") }
    // Seven groups, not seventeen sections: several held one or two settings, and the index was
    // louder than the settings. Sub-headings inside a group keep their keys, so deep links such
    // as SETTINGS_SECTION_UPDATES still land.
    val sections = SETTINGS_GROUPS

    // The group being read: the last group header at or above the top of the list, or, when the
    // first header in view sits lower down, the group before it.
    var activeGroup by remember { mutableStateOf(sections.first()) }
    LaunchedEffect(listState) {
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo
                .mapNotNull { info -> (info.key as? String)?.takeIf { it.startsWith("group:") }?.let { it.removePrefix("group:") to info.offset } }
        }.collect { headers ->
            val first = headers.firstOrNull() ?: return@collect
            activeGroup = headers.lastOrNull { it.second <= 120 }?.first
                ?: sections.getOrNull(sections.indexOf(first.first) - 1)
                ?: first.first
        }
    }

    // Wide windows get a section index beside the list (click to jump). Every width gets the
    // filter in a fixed header, which hides the setting rows that do not mention what was typed.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Settings",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = filter,
                onValueChange = {
                    filter = it
                    scope.launch { listState.scrollToItem(0) }
                },
                placeholder = { Text("Filter settings") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                singleLine = true,
                shape = RoundedCornerShape(50),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = glassTint(MaterialTheme.colorScheme.surfaceContainer),
                    focusedContainerColor = glassTint(MaterialTheme.colorScheme.surfaceContainer),
                    unfocusedBorderColor = Color.Transparent
                ),
                modifier = Modifier.width(260.dp).suppressMediaKeys()
            )
        }
        Row(Modifier.fillMaxSize()) {
            if (wide) {
                Column(
                    Modifier.width(200.dp).fillMaxHeight().verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, top = 12.dp, bottom = 16.dp)
                ) {
                    sections.forEach { name ->
                        val active = name == activeGroup
                        Text(
                            name,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 1.dp)
                                .clip(RoundedCornerShape(50))
                                .background(if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                .clickable { scope.launch { scrollToKey("group:$name") } }
                                .padding(horizontal = 14.dp, vertical = 9.dp)
                        )
                    }
                }
            }
            CompositionLocalProvider(LocalSettingsFilter provides filter) {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxHeight().padding(16.dp),
                // While filtering most items draw nothing, and a fixed gap between each of them
                // added up to screens of empty space (issue #32). Matches pad themselves instead.
                verticalArrangement = if (filter.isBlank()) Arrangement.spacedBy(8.dp) else Arrangement.Top
            ) {

                item(key = "group:Account") {
                    SettingsGroupHeader("Account")
                }


                if (filter.isBlank()) item {
                    if (authState.isLoggedIn && authState.accountInfo != null) {
                        // Logged in - show account card
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Avatar
                                if (authState.accountInfo?.avatarUrl != null) {
                                    AsyncImage(
                                        model = authState.accountInfo?.avatarUrl,
                                        contentDescription = "Profile",
                                        modifier = Modifier
                                            .size(56.dp)
                                            .clip(CircleShape),
                                        contentScale = ContentScale.Crop
                                    )
                                } else {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(56.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = authState.accountInfo?.name?.firstOrNull()?.uppercase() ?: "?",
                                                style = MaterialTheme.typography.titleLarge,
                                                color = MaterialTheme.colorScheme.onPrimary
                                            )
                                        }
                                    }
                                }

                                Spacer(Modifier.width(16.dp))

                                // Account info
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = authState.accountInfo?.name ?: "Unknown",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    if (authState.accountInfo?.email?.isNotBlank() == true) {
                                        Text(
                                            text = authState.accountInfo?.email ?: "",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (authState.accountInfo?.channelHandle?.isNotBlank() == true) {
                                        Text(
                                            text = authState.accountInfo?.channelHandle?.let { handle ->
                                                if (handle.startsWith("@")) handle else "@$handle"
                                            } ?: "",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }

                                // Logout button
                                Tip("Sign Out") {
                                    FilledTonalIconButton(
                                        onClick = { showLogoutDialog = true }
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.Logout, "Sign Out")
                                    }
                                }
                            }
                        }
                    } else {
                        // Not logged in - show sign in prompt
                        Card(
                            modifier = Modifier.fillMaxWidth().clickable { onLoginClick() },
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.AccountCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(48.dp),
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                                )

                                Spacer(Modifier.width(16.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "Sign in to YouTube Music",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        "Access your playlists, liked songs, and more",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                Icon(
                                    Icons.Default.ChevronRight,
                                    contentDescription = null
                                )
                            }
                        }
                    }
                }

                if (filter.isBlank()) item {
                    AccountSwitcher(onAddAccount = onLoginClick)
                }

                item(key = "group:Playback & audio") {
                    SettingsGroupHeader("Playback & audio")
                }


                item {
                    var expanded by remember { mutableStateOf(false) }
                    SettingsItem(
                        icon = Icons.Default.HighQuality,
                        title = "Audio Quality",
                        subtitle = preferences.audioQuality.displayName +
                            " · downloads always take the best stream YouTube offers",
                        onClick = { expanded = true }
                    ) {
                        LyMenu(
                            expanded = expanded,
                            onDismissRequest = { expanded = false }
                        ) {
                            AudioQuality.entries.forEach { quality ->
                                DropdownMenuItem(
                                    text = { Text(quality.displayName) },
                                    onClick = {
                                        PreferencesManager.setAudioQuality(quality)
                                        expanded = false
                                    },
                                    leadingIcon = {
                                        if (preferences.audioQuality == quality) {
                                            Icon(Icons.Default.Check, null)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }


                item {
                    SettingsItem(
                        icon = Icons.Default.Speed,
                        title = "Skip Silence",
                        subtitle = "Automatically skip silent parts",
                        trailing = {
                            Switch(
                                checked = preferences.skipSilence,
                                onCheckedChange = { PreferencesManager.setSkipSilence(it) }
                            )
                        }
                    )
                }

                item {
                    SettingsItem(
                        icon = Icons.AutoMirrored.Filled.VolumeUp,
                        title = "Normalize Audio",
                        subtitle = "Keep volume consistent across tracks",
                        trailing = {
                            Switch(
                                checked = preferences.normalizeAudio,
                                onCheckedChange = { PreferencesManager.setNormalizeAudio(it) }
                            )
                        }
                    )
                }

                item {
                    SettingsItem(
                        icon = Icons.AutoMirrored.Filled.QueueMusic,
                        title = "Remember Queue",
                        subtitle = "Restore queue on app restart",
                        trailing = {
                            Switch(
                                checked = preferences.persistQueue,
                                onCheckedChange = { PreferencesManager.setPersistQueue(it) }
                            )
                        }
                    )
                }

                item {
                    var expanded by remember { mutableStateOf(false) }
                    SettingsItem(
                        icon = Icons.Default.SwapHoriz,
                        title = "Crossfade",
                        subtitle = if (preferences.crossfadeSec == 0) "Off"
                        else "${preferences.crossfadeSec} seconds",
                        onClick = { expanded = true }
                    ) {
                        LyMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            listOf(0, 1, 2, 3, 5, 8, 12).forEach { sec ->
                                DropdownMenuItem(
                                    text = { Text(if (sec == 0) "Off" else "$sec seconds") },
                                    onClick = {
                                        PreferencesManager.setCrossfadeSec(sec)
                                        expanded = false
                                    },
                                    leadingIcon = {
                                        if (preferences.crossfadeSec == sec) Icon(Icons.Default.Check, null)
                                    }
                                )
                            }
                        }
                    }
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.Radio,
                        title = "Autoplay",
                        subtitle = "Keep playing similar songs when your queue runs out",
                        trailing = {
                            Switch(
                                checked = preferences.autoplay,
                                onCheckedChange = { PreferencesManager.setAutoplay(it) }
                            )
                        }
                    )
                }

                sponsorBlockSettings(preferences)

                item(key = "group:Lyrics") {
                    SettingsGroupHeader("Lyrics")
                }


                item {
                    SettingsItem(
                        icon = Icons.Default.FormatSize,
                        title = "Lyrics Text Size",
                        subtitle = "${preferences.lyricsTextSize.toInt()} pt",
                        trailing = {
                            Slider(
                                value = preferences.lyricsTextSize,
                                onValueChange = { PreferencesManager.setLyricsTextSize(it) },
                                valueRange = 12f..32f,
                                steps = 9,
                                modifier = Modifier.width(160.dp)
                                    .wheelStep({ PreferencesManager.preferences.value.lyricsTextSize }, 2f, 12f..32f) {
                                        PreferencesManager.setLyricsTextSize(it)
                                    }
                            )
                        }
                    )
                }

                item {
                    var expanded by remember { mutableStateOf(false) }
                    SettingsItem(
                        icon = Icons.Default.FormatAlignLeft,
                        title = "Lyrics Alignment",
                        subtitle = preferences.lyricsPosition.name.lowercase().replaceFirstChar { it.uppercase() },
                        onClick = { expanded = true }
                    ) {
                        LyMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            com.lyrenne.desktop.settings.LyricsPosition.entries.forEach { pos ->
                                DropdownMenuItem(
                                    text = { Text(pos.name.lowercase().replaceFirstChar { it.uppercase() }) },
                                    onClick = {
                                        PreferencesManager.setLyricsPosition(pos)
                                        expanded = false
                                    },
                                    leadingIcon = {
                                        if (preferences.lyricsPosition == pos) Icon(Icons.Default.Check, null)
                                    }
                                )
                            }
                        }
                    }
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.TouchApp,
                        title = "Click Lyrics to Seek",
                        subtitle = "Jump to a line by clicking it",
                        trailing = {
                            Switch(
                                checked = preferences.lyricsClickToSeek,
                                onCheckedChange = { PreferencesManager.setLyricsClickToSeek(it) }
                            )
                        }
                    )
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.Translate,
                        title = "Romanize Lyrics",
                        subtitle = "Show how Japanese, Korean, Chinese, Cyrillic and other scripts read, under each line",
                        trailing = {
                            Switch(
                                checked = preferences.lyricsRomanize,
                                onCheckedChange = { PreferencesManager.setLyricsRomanize(it) }
                            )
                        }
                    )
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.CenterFocusStrong,
                        title = "Focus on the Sung Line",
                        subtitle = "Soften the other lines. Point at the lyrics to read ahead",
                        trailing = {
                            Switch(
                                checked = preferences.lyricsFocus,
                                onCheckedChange = { PreferencesManager.setLyricsFocus(it) }
                            )
                        }
                    )
                }

                lyricsSourceSettings(preferences)

                item(key = "group:Library & content") {
                    SettingsGroupHeader("Library & content")
                }


                item {
                    var expanded by remember { mutableStateOf(false) }
                    SettingsItem(
                        icon = Icons.Default.Public,
                        title = "Content Country",
                        subtitle = if (preferences.contentCountry == "system") "System default" else preferences.contentCountry,
                        onClick = { expanded = true }
                    ) {
                        LyMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            contentCountries.forEach { (code, name) ->
                                DropdownMenuItem(
                                    text = { Text(name) },
                                    onClick = {
                                        PreferencesManager.setContentCountry(code)
                                        com.lyrenne.desktop.applyNetworkPreferences()
                                        expanded = false
                                    },
                                    leadingIcon = {
                                        if (preferences.contentCountry == code) Icon(Icons.Default.Check, null)
                                    }
                                )
                            }
                        }
                    }
                }

                item {
                    var expanded by remember { mutableStateOf(false) }
                    SettingsItem(
                        icon = Icons.Default.Language,
                        title = "Content Language",
                        subtitle = if (preferences.contentLanguage == "system") "System default" else preferences.contentLanguage,
                        onClick = { expanded = true }
                    ) {
                        LyMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            contentLanguages.forEach { (code, name) ->
                                DropdownMenuItem(
                                    text = { Text(name) },
                                    onClick = {
                                        PreferencesManager.setContentLanguage(code)
                                        com.lyrenne.desktop.applyNetworkPreferences()
                                        expanded = false
                                    },
                                    leadingIcon = {
                                        if (preferences.contentLanguage == code) Icon(Icons.Default.Check, null)
                                    }
                                )
                            }
                        }
                    }
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.Block,
                        title = "Hide Explicit Content",
                        subtitle = "Filter explicit songs and albums from search, home and explore",
                        trailing = {
                            Switch(
                                checked = preferences.hideExplicit,
                                onCheckedChange = { PreferencesManager.setHideExplicit(it) }
                            )
                        }
                    )
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.Recommend,
                        title = "Quick Picks",
                        subtitle = "Show recommendations based on your last listen",
                        trailing = {
                            Switch(
                                checked = preferences.quickPicks,
                                onCheckedChange = { PreferencesManager.setQuickPicks(it) }
                            )
                        }
                    )
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.Shuffle,
                        title = "Randomize Home Sections",
                        subtitle = "Shuffle the order of home feed sections",
                        trailing = {
                            Switch(
                                checked = preferences.homeRandomize,
                                onCheckedChange = { PreferencesManager.setHomeRandomize(it) }
                            )
                        }
                    )
                }


                item {
                    SettingsItem(
                        icon = Icons.Default.Favorite,
                        title = "Auto-Download on Like",
                        subtitle = "Download songs automatically when you like them",
                        trailing = {
                            Switch(
                                checked = preferences.autoDownloadOnLike,
                                onCheckedChange = { PreferencesManager.setAutoDownloadOnLike(it) }
                            )
                        }
                    )
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.Sync,
                        title = "Sync Library on Startup",
                        subtitle = "Automatically fetch new liked songs, albums, artists, and playlists",
                        trailing = {
                            Switch(
                                checked = preferences.autoSyncOnStartup,
                                onCheckedChange = { PreferencesManager.setAutoSyncOnStartup(it) }
                            )
                        }
                    )
                }

                item(key = "section:Privacy") {
                    SettingsSectionHeader("Privacy")
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.History,
                        title = "Pause Listen History",
                        subtitle = "Stop recording plays for stats and history",
                        trailing = {
                            Switch(
                                checked = preferences.pauseListenHistory,
                                onCheckedChange = { PreferencesManager.setPauseListenHistory(it) }
                            )
                        }
                    )
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.CloudSync,
                        title = "Count Plays on YouTube",
                        subtitle = "Songs you finish here join your YouTube Music history, like plays on your phone. " +
                            "Recommendations and Mix then learn from every device",
                        trailing = {
                            Switch(
                                checked = preferences.reportPlaysToYouTube,
                                onCheckedChange = { PreferencesManager.setReportPlaysToYouTube(it) }
                            )
                        }
                    )
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.SearchOff,
                        title = "Pause Search History",
                        subtitle = "Stop saving your search queries",
                        trailing = {
                            Switch(
                                checked = preferences.pauseSearchHistory,
                                onCheckedChange = { PreferencesManager.setPauseSearchHistory(it) }
                            )
                        }
                    )
                }

                item(key = "group:Appearance") {
                    SettingsGroupHeader("Appearance")
                }


                item {
                    // Three choices inline. A dropdown opened detached from its row, over the
                    // account card.
                    SettingsItem(
                        icon = Icons.Default.DarkMode,
                        title = "Theme",
                        subtitle = "Follow the system, or always light or dark",
                        trailing = {
                            com.lyrenne.desktop.ui.components.LySegmented(
                                listOf(ThemeMode.SYSTEM, ThemeMode.LIGHT, ThemeMode.DARK), preferences.themeMode,
                                label = { when (it) { ThemeMode.SYSTEM -> "System"; ThemeMode.LIGHT -> "Light"; else -> "Dark" } },
                                onSelect = { PreferencesManager.setThemeMode(it) }
                            )
                        }
                    )
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.Animation,
                        title = "Reduce Motion",
                        subtitle = "Keep the background, covers and lyrics still. Saves some power on older PCs",
                        trailing = {
                            Switch(
                                checked = preferences.reduceMotion,
                                onCheckedChange = { PreferencesManager.setReduceMotion(it) }
                            )
                        }
                    )
                }

                item(key = "section:Stage and Rewind") {
                    SettingsSectionHeader("Stage and Rewind")
                    com.lyrenne.desktop.ui.stage.StageRewindSettings(LocalSettingsFilter.current)
                }

                item(key = "group:Integrations") {
                    SettingsGroupHeader("Integrations")
                }

                item(key = "section:Discord") {
                    SettingsSectionHeader("Discord")
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.Gamepad,
                        title = "Discord Rich Presence",
                        subtitle = if (preferences.discordRpcEnabled)
                            "Showing what you're listening to on Discord"
                        else
                            "Show what you're listening to on Discord",
                        trailing = {
                            Switch(
                                checked = preferences.discordRpcEnabled,
                                onCheckedChange = { PreferencesManager.setDiscordRpcEnabled(it) }
                            )
                        }
                    )
                }

                item(key = "section:Lyrenne Link") {
                    com.lyrenne.desktop.ui.link.LyrenneLinkSettings(filter)
                }

                item(key = "section:Last.fm") {
                    SettingsSectionHeader("Last.fm")
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.MusicNote,
                        title = "Last.fm Scrobbling",
                        subtitle = if (preferences.lastFmEnabled) "Enabled" else "Disabled",
                        trailing = {
                            Switch(
                                checked = preferences.lastFmEnabled,
                                onCheckedChange = { PreferencesManager.setLastFmEnabled(it) }
                            )
                        }
                    )
                }

                item {
                    var apiKey by remember(preferences.lastFmApiKey) {
                        mutableStateOf(preferences.lastFmApiKey ?: "")
                    }
                    var secret by remember(preferences.lastFmSecret) {
                        mutableStateOf(preferences.lastFmSecret ?: "")
                    }
                    var username by remember { mutableStateOf("") }
                    var password by remember { mutableStateOf("") }
                    var loginStatus by remember { mutableStateOf<String?>(null) }
                    var isLoggingIn by remember { mutableStateOf(false) }

                    // The key fields used to sit on the page whether or not scrobbling was wanted.
                    if (preferences.lastFmEnabled || preferences.lastFmSessionKey != null) Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        if (preferences.lastFmSessionKey == null) {
                            Text(
                                "Last.fm needs an API key of your own: create one (free) with the link below, then sign in.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(bottom = 8.dp)
                            )
                        }
                        if (preferences.lastFmSessionKey != null) {
                            // Already authenticated
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "Connected as ${preferences.lastFmUsername ?: "Unknown"}",
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                    }
                                    TextButton(onClick = {
                                        PreferencesManager.setLastFmCredentials(null, null, null, null)
                                    }) {
                                        Text("Disconnect")
                                    }
                                }
                            }
                        } else {
                            // Login form
                            OutlinedTextField(
                                value = apiKey,
                                onValueChange = { apiKey = it },
                                modifier = Modifier.fillMaxWidth().suppressMediaKeys(),
                                label = { Text("API Key") },
                                singleLine = true
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = secret,
                                onValueChange = { secret = it },
                                modifier = Modifier.fillMaxWidth().suppressMediaKeys(),
                                label = { Text("Shared Secret") },
                                singleLine = true
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = username,
                                onValueChange = { username = it },
                                modifier = Modifier.fillMaxWidth().suppressMediaKeys(),
                                label = { Text("Username") },
                                singleLine = true
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                modifier = Modifier.fillMaxWidth().suppressMediaKeys(),
                                label = { Text("Password") },
                                singleLine = true,
                                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation()
                            )
                            Spacer(Modifier.height(8.dp))

                            if (loginStatus != null) {
                                Text(
                                    loginStatus!!,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (loginStatus!!.startsWith("Error"))
                                        MaterialTheme.colorScheme.error
                                    else
                                        MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.height(4.dp))
                            }

                            LyButton(
                                onClick = {
                                    if (apiKey.isBlank() || secret.isBlank() || username.isBlank() || password.isBlank()) {
                                        loginStatus = "Error: All fields are required"
                                        return@LyButton
                                    }
                                    isLoggingIn = true
                                    loginStatus = null
                                    scope.launch {
                                        LastFmManager.login(apiKey, secret, username, password)
                                            .onSuccess { sessionKey ->
                                                PreferencesManager.setLastFmCredentials(apiKey, secret, sessionKey, username)
                                                loginStatus = "Connected successfully!"
                                                password = ""
                                            }
                                            .onFailure { e ->
                                                loginStatus = "Error: ${e.message}"
                                            }
                                        isLoggingIn = false
                                    }
                                },
                                enabled = !isLoggingIn
                            ) {
                                if (isLoggingIn) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text("Sign in to Last.fm")
                            }

                            Spacer(Modifier.height(4.dp))
                            TextButton(onClick = {
                                try {
                                    com.lyrenne.desktop.Platform.open("https://www.last.fm/api/account/create")
                                } catch (_: Exception) {}
                            }) {
                                Text("Get API key from Last.fm")
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }

                listenBrainzSettings(preferences)

                if (com.lyrenne.desktop.Platform.isWindows) item(key = "section:Windows") {
                    SettingsSectionHeader("Windows")
                }

                if (com.lyrenne.desktop.Platform.isWindows) item {
                    SettingsItem(
                        icon = Icons.Default.PlayCircle,
                        title = "Name Lyrenne in Windows media controls",
                        subtitle = if (preferences.windowsMediaAppName)
                            "Windows shows the Now Playing card as Lyrenne. Uses a Start Menu shortcut, " +
                                "the only file Lyrenne writes outside its own folder."
                        else
                            "Windows shows the Now Playing card as \"Unknown app\"",
                        trailing = {
                            Switch(
                                checked = preferences.windowsMediaAppName,
                                onCheckedChange = {
                                    PreferencesManager.setWindowsMediaAppName(it)
                                    WindowsStartMenuShortcut.apply(it)
                                }
                            )
                        }
                    )
                }

                gameModeSettings(preferences.gameMode)

                item(key = "group:System") {
                    SettingsGroupHeader("System")
                }


                // No tray (GNOME): hiding the window would leave no way back, so the option is not offered.
                if (com.lyrenne.desktop.notification.DesktopNotification.trayActive) item {
                    SettingsItem(
                        icon = Icons.Default.DesktopWindows,
                        title = "Minimize to Tray on Close",
                        subtitle = "Keep running in the system tray when the window is closed",
                        trailing = {
                            Switch(
                                checked = preferences.minimizeToTray,
                                onCheckedChange = { PreferencesManager.setMinimizeToTray(it) }
                            )
                        }
                    )
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.Minimize,
                        title = "Start Minimized",
                        subtitle = "Open in the taskbar instead of showing the window",
                        trailing = {
                            Switch(
                                checked = preferences.startMinimized,
                                onCheckedChange = { PreferencesManager.setStartMinimized(it) }
                            )
                        }
                    )
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.PictureInPictureAlt,
                        title = "Floating Mini Player",
                        subtitle = "A small round player that stays on top of other apps while Lyrenne " +
                            "is minimized or in the tray. Drag it anywhere, double-click it to open Lyrenne",
                        trailing = {
                            Switch(
                                checked = preferences.floatingPlayer,
                                onCheckedChange = { PreferencesManager.setFloatingPlayer(it) }
                            )
                        }
                    )
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.Notifications,
                        title = "Song Change Notifications",
                        subtitle = "Show a notification when the song changes",
                        trailing = {
                            Switch(
                                checked = preferences.notificationsEnabled,
                                onCheckedChange = { PreferencesManager.setNotificationsEnabled(it) }
                            )
                        }
                    )
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.Rocket,
                        title = "Run First-Time Setup Again",
                        subtitle = "Walk back through sign-in, folders and integrations",
                        onClick = onRerunSetup
                    )
                }

                item(key = "section:Network") {
                    SettingsSectionHeader("Network")
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.VpnLock,
                        title = "Use Proxy",
                        subtitle = if (preferences.proxyEnabled)
                            "${preferences.proxyType.name} ${preferences.proxyHost}:${preferences.proxyPort}"
                        else
                            "Route YouTube traffic through a proxy",
                        trailing = {
                            Switch(
                                checked = preferences.proxyEnabled,
                                onCheckedChange = {
                                    PreferencesManager.setProxyEnabled(it)
                                    com.lyrenne.desktop.applyNetworkPreferences()
                                }
                            )
                        }
                    )
                }

                if (preferences.proxyEnabled) {
                    item {
                        ProxyConfigCard(
                            type = preferences.proxyType,
                            host = preferences.proxyHost,
                            port = preferences.proxyPort,
                            username = preferences.proxyUsername,
                            password = preferences.proxyPassword
                        )
                    }
                }

                item(key = "section:Storage") {
                    SettingsSectionHeader("Storage")
                }

                item {
                    val downloadDir = PreferencesManager.getDownloadDirectory().absolutePath
                    SettingsItem(
                        icon = Icons.Default.Folder,
                        title = "Downloads Location",
                        subtitle = downloadDir,
                        onClick = {
                            val chooser = JFileChooser(downloadDir).apply {
                                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                                dialogTitle = "Choose Downloads Folder"
                            }
                            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                PreferencesManager.setDownloadPath(chooser.selectedFile.absolutePath)
                            }
                        },
                        trailing = {
                            Tip("Open folder") {
                                IconButton(onClick = {
                                    try {
                                        val dir = PreferencesManager.getDownloadDirectory()
                                        if (dir.exists()) com.lyrenne.desktop.Platform.open(dir.path)
                                    } catch (_: Exception) {}
                                }) {
                                    Icon(Icons.Default.FolderOpen, "Open folder")
                                }
                            }
                        }
                    )
                }

                item {
                    val exportState by CarExport.state.collectAsState()
                    val exportRunning = exportState is CarExport.ExportState.Running
                    SettingsItem(
                        icon = Icons.Default.DirectionsCar,
                        title = "Normalize Folder for Car / USB",
                        subtitle = when (val s = exportState) {
                            is CarExport.ExportState.Running ->
                                "Converting ${s.done + 1}/${s.total}: ${s.current}"
                            is CarExport.ExportState.Finished ->
                                "Done: ${s.ok} file(s) in ${s.outDir.absolutePath}" +
                                    if (s.failed > 0) " (${s.failed} failed)" else ""
                            is CarExport.ExportState.Failed -> s.message
                            else -> "Pick a folder of downloaded tracks. Writes evened-out stereo MP3s to a Normalized subfolder"
                        },
                        onClick = {
                            if (exportRunning) return@SettingsItem
                            val chooser = JFileChooser(PreferencesManager.getDownloadDirectory()).apply {
                                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                                dialogTitle = "Choose Folder to Normalize"
                            }
                            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                CarExport.normalizeFolder(chooser.selectedFile)
                            }
                        },
                        trailing = {
                            if (exportRunning) {
                                TextButton(onClick = { CarExport.cancel() }) { Text("Cancel") }
                            } else {
                                val done = exportState as? CarExport.ExportState.Finished
                                if (done != null) {
                                    Tip("Open folder") {
                                        IconButton(onClick = {
                                            try {
                                                if (done.outDir.exists()) com.lyrenne.desktop.Platform.open(done.outDir.path)
                                            } catch (_: Exception) {}
                                        }) {
                                            Icon(Icons.Default.FolderOpen, "Open folder")
                                        }
                                    }
                                }
                            }
                        }
                    )
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.Speaker,
                        title = "Force Dual Mono on Export",
                        subtitle = "Fold left and right together so tracks mastered on one side play from both car speakers",
                        trailing = {
                            Switch(
                                checked = preferences.carExportDualMono,
                                onCheckedChange = { PreferencesManager.setCarExportDualMono(it) }
                            )
                        }
                    )
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.Delete,
                        title = "Clear Cache",
                        subtitle = "Currently using ${formatBytes(cacheSize)}",
                        onClick = { showClearCacheDialog = true }
                    )
                }

                item(key = "section:Backup & Restore") {
                    SettingsSectionHeader("Backup & Restore")
                }

                item { com.lyrenne.desktop.ui.movein.MoveInSettingsRows(LocalSettingsFilter.current) }

                item {
                    var backupStatus by remember { mutableStateOf<String?>(null) }
                    SettingsItem(
                        icon = Icons.Default.Save,
                        title = "Back Up Data",
                        subtitle = backupStatus ?: "Export settings, library database and login to a ZIP",
                        onClick = {
                            val target = NativeFileDialog.save(
                                title = "Save Backup",
                                defaultName = com.lyrenne.desktop.backup.BackupManager.defaultBackupFileName()
                            )
                            if (target != null) {
                                com.lyrenne.desktop.backup.BackupManager.exportBackup(target)
                                    .onSuccess { count ->
                                        backupStatus = "Backup saved (${count} files): ${target.name}"
                                    }
                                    .onFailure { e ->
                                        backupStatus = "Backup failed: ${e.message}"
                                    }
                            }
                        }
                    )
                }

                item {
                    var restoreStatus by remember { mutableStateOf<String?>(null) }
                    var showRestartNotice by remember { mutableStateOf(false) }
                    SettingsItem(
                        icon = Icons.Default.SettingsBackupRestore,
                        title = "Restore from Backup",
                        subtitle = restoreStatus ?: "Import a previously exported backup ZIP",
                        onClick = {
                            val source = NativeFileDialog.open("Choose Backup ZIP", extension = "zip")
                            if (source != null) {
                                com.lyrenne.desktop.backup.BackupManager.importBackup(source)
                                    .onSuccess { count ->
                                        restoreStatus = "Restored $count files. Restart Lyrenne to apply"
                                        showRestartNotice = true
                                    }
                                    .onFailure { e ->
                                        restoreStatus = "Restore failed: ${e.message}"
                                    }
                            }
                        }
                    )
                    if (showRestartNotice) {
                        Text(
                            "Restart the app for restored data to take effect.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 56.dp, top = 4.dp)
                        )
                    }
                }

                // Updates section. Keyed so the update badge can deep-link here; see the LaunchedEffect

                item(key = SETTINGS_SECTION_UPDATES) {
                    SettingsSectionHeader("Updates")
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.Update,
                        title = "Check for Updates on Launch",
                        subtitle = "Look shortly after starting, and notify if a new version is available",
                        trailing = {
                            Switch(
                                checked = preferences.checkUpdatesOnLaunch,
                                onCheckedChange = { PreferencesManager.setCheckUpdatesOnLaunch(it) }
                            )
                        }
                    )
                }

                item {
                    val updateState by AutoUpdater.updateState.collectAsState()

                    when (val state = updateState) {
                        is AutoUpdater.UpdateState.Idle -> {
                            SettingsItem(
                                icon = Icons.Default.Update,
                                title = "Check for Updates",
                                subtitle = "Current version: ${AutoUpdater.CURRENT_VERSION}",
                                onClick = { AutoUpdater.checkForUpdates() }
                            )
                        }
                        is AutoUpdater.UpdateState.Checking -> {
                            SettingsItem(
                                icon = Icons.Default.Update,
                                title = "Checking for updates...",
                                subtitle = "Contacting GitHub",
                                trailing = {
                                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                                }
                            )
                        }
                        is AutoUpdater.UpdateState.UpToDate -> {
                            SettingsItem(
                                icon = Icons.Default.CheckCircle,
                                title = "Up to date",
                                subtitle = "Version ${AutoUpdater.CURRENT_VERSION} is the latest",
                                onClick = { AutoUpdater.dismiss() }
                            )
                        }
                        is AutoUpdater.UpdateState.UpdateAvailable -> {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                                )
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.NewReleases, null, tint = MaterialTheme.colorScheme.primary)
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                "Update available: v${state.version}",
                                                style = MaterialTheme.typography.titleSmall
                                            )
                                            Text(
                                                if (AutoUpdater.canSelfUpdate) "Download size: ${formatBytes(state.downloadSize)}"
                                                else AutoUpdater.updateHint,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    if (state.releaseNotes != null) {
                                        Spacer(Modifier.height(8.dp))
                                        com.lyrenne.desktop.ui.components.ReleaseNotesText(state.releaseNotes)
                                    }
                                    Spacer(Modifier.height(12.dp))
                                    Row {
                                        if (AutoUpdater.canSelfUpdate) {
                                            LyButton(onClick = { AutoUpdater.downloadAndInstall() }) {
                                                Text("Download & Install")
                                            }
                                            Spacer(Modifier.width(8.dp))
                                        }
                                        if (state.releaseUrl != null) {
                                            TextButton(onClick = {
                                                com.lyrenne.desktop.Platform.open(state.releaseUrl)
                                            }) {
                                                Text(if (com.lyrenne.desktop.Platform.isMac) "Download" else "View Release")
                                            }
                                        }
                                        Spacer(Modifier.weight(1f))
                                        TextButton(onClick = { AutoUpdater.dismiss() }) {
                                            Text("Dismiss")
                                        }
                                    }
                                }
                            }
                        }
                        is AutoUpdater.UpdateState.Downloading -> {
                            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                                SettingsItem(
                                    icon = Icons.Default.Download,
                                    title = "Downloading v${state.version}...",
                                    subtitle = "${(state.progress * 100).toInt()}%"
                                )
                                LinearProgressIndicator(
                                    progress = { state.progress },
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                                )
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                        is AutoUpdater.UpdateState.ReadyToInstall -> {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.3f)
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.SystemUpdate, null, tint = MaterialTheme.colorScheme.tertiary)
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "v${state.version} ready to install",
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        Text(
                                            if (com.lyrenne.desktop.Platform.isLinux) "Asks for your password, then restarts the app"
                                            else "The app will restart to apply the update",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    LyButton(onClick = { AutoUpdater.applyUpdate() }) {
                                        Text("Restart & Update")
                                    }
                                }
                            }
                        }
                        is AutoUpdater.UpdateState.Error -> {
                            SettingsItem(
                                icon = Icons.Default.ErrorOutline,
                                title = "Update error",
                                subtitle = state.message,
                                onClick = { AutoUpdater.dismiss() }
                            )
                        }
                    }
                }

                item(key = "section:About") {
                    SettingsSectionHeader("About")
                }

                item {
                    // Easter egg: triple-click Version
                    var clickCount by remember { mutableIntStateOf(0) }
                    var showEasterEgg by remember { mutableStateOf(false) }

                    if (showEasterEgg) {
                        AlertDialog(
                            onDismissRequest = { showEasterEgg = false },
                            text = {
                                Text(
                                    "Citizenship <3",
                                    style = MaterialTheme.typography.titleMedium,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            },
                            confirmButton = {}
                        )
                    }

                    SettingsItem(
                        icon = Icons.Default.Info,
                        title = "Version",
                        subtitle = "${AutoUpdater.CURRENT_VERSION} (Desktop)",
                        onClick = {
                            clickCount++
                            if (clickCount >= 3) {
                                clickCount = 0
                                showEasterEgg = true
                            }
                        }
                    )
                }

                item {
                    // The log, from inside the app: copy it into a message, or show the file.
                    // Read when pressed, so it is this session's log as it stands now.
                    var copied by remember { mutableStateOf(false) }
                    LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(2000); copied = false } }
                    val logFile = com.lyrenne.desktop.currentLogFile
                    SettingsItem(
                        icon = Icons.Default.Description,
                        title = "Log",
                        subtitle = if (copied) "Copied. Paste it into a message to send it"
                            else "What Lyrenne did this session, for sending when something goes wrong",
                        trailing = {
                            Row {
                                TextButton(
                                    enabled = logFile != null,
                                    onClick = {
                                        val text = runCatching { logFile!!.readText() }.getOrDefault("")
                                        // A whole session can be long; the end is what explains a problem.
                                        com.lyrenne.desktop.link.LyrenneLink.copyToClipboard(text.takeLast(200_000))
                                        copied = true
                                    }
                                ) { Text("Copy") }
                                TextButton(
                                    enabled = logFile != null,
                                    onClick = { logFile?.let { com.lyrenne.desktop.Platform.reveal(it) } }
                                ) { Text(if (com.lyrenne.desktop.Platform.isMac) "Show in Finder" else "Show file") }
                            }
                        }
                    )
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.Code,
                        title = "Source Code",
                        subtitle = "View on GitHub",
                        onClick = {
                            try {
                                com.lyrenne.desktop.Platform.open("https://github.com/Doctordefector/Lyrenne")
                            } catch (e: Exception) {
                                // Ignore
                            }
                        }
                    )
                }

                item {
                    SettingsItem(
                        icon = Icons.Default.BugReport,
                        title = "Report Issue",
                        subtitle = "Help improve the app",
                        onClick = {
                            try {
                                com.lyrenne.desktop.Platform.open("https://github.com/Doctordefector/Lyrenne/issues/new")
                            } catch (e: Exception) {
                                // Ignore
                            }
                        }
                    )
                }

                item {
                    Text(
                        text = "Made by Andrei with love ❤",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 24.dp)
                    )
                }

                // Spacer at bottom
                item {
                    Spacer(Modifier.height(32.dp))
                }
            }
            }
        }
        }
    }
}

val SETTINGS_GROUPS = listOf(
    "Account", "Playback & audio", "Lyrics", "Library & content", "Appearance", "Integrations", "Game Mode", "System"
)

@Composable
internal fun SettingsGroupHeader(title: String) {
    // While filtering, a header would mostly sit above nothing.
    if (LocalSettingsFilter.current.isNotBlank()) return
    Text(
        text = title,
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = 20.dp, bottom = 4.dp)
    )
}

/** A heading inside a group (Privacy, Last.fm, Updates). */
@Composable
internal fun SettingsSectionHeader(title: String) {
    if (LocalSettingsFilter.current.isNotBlank()) return
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp, start = 16.dp)
    )
}

@Composable
internal fun SettingsItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
    content: @Composable (() -> Unit)? = null
) {
    val filter = LocalSettingsFilter.current
    if (filter.isNotBlank() && !title.contains(filter, ignoreCase = true) &&
        !subtitle.contains(filter, ignoreCase = true)
    ) return
    ListItem(
        modifier = Modifier.padding(vertical = if (filter.isBlank()) 0.dp else 4.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        leadingContent = {
            Icon(icon, contentDescription = null)
        },
        trailingContent = trailing
    )
    content?.invoke()
}

private fun formatBytes(bytes: Long): String {
    return when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        bytes < 1024 * 1024 * 1024 -> "${bytes / (1024 * 1024)} MB"
        else -> "%.1f GB".format(bytes / (1024.0 * 1024 * 1024))
    }
}

@Composable
private fun ProxyConfigCard(
    type: com.lyrenne.desktop.settings.ProxyType,
    host: String,
    port: Int,
    username: String,
    password: String
) {
    var editType by remember(type) { mutableStateOf(type) }
    var editHost by remember(host) { mutableStateOf(host) }
    var editPort by remember(port) { mutableStateOf(port.toString()) }
    var editUser by remember(username) { mutableStateOf(username) }
    var editPass by remember(password) { mutableStateOf(password) }

    Card(modifier = Modifier.fillMaxWidth().padding(start = 40.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                com.lyrenne.desktop.settings.ProxyType.entries.forEach { proxyType ->
                    FilterChip(
                        colors = selectedChipColors(),
                        selected = editType == proxyType,
                        onClick = { editType = proxyType },
                        label = { Text(proxyType.name) }
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = editHost,
                    onValueChange = { editHost = it },
                    label = { Text("Host") },
                    singleLine = true,
                    modifier = Modifier.weight(2f).suppressMediaKeys()
                )
                OutlinedTextField(
                    value = editPort,
                    onValueChange = { editPort = it.filter { c -> c.isDigit() }.take(5) },
                    label = { Text("Port") },
                    singleLine = true,
                    modifier = Modifier.weight(1f).suppressMediaKeys()
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = editUser,
                    onValueChange = { editUser = it },
                    label = { Text("Username (optional)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f).suppressMediaKeys()
                )
                OutlinedTextField(
                    value = editPass,
                    onValueChange = { editPass = it },
                    label = { Text("Password (optional)") },
                    singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    modifier = Modifier.weight(1f).suppressMediaKeys()
                )
            }
            LyButton(
                onClick = {
                    PreferencesManager.setProxyConfig(
                        type = editType,
                        host = editHost.trim(),
                        port = editPort.toIntOrNull() ?: 8080,
                        username = editUser.trim(),
                        password = editPass
                    )
                    com.lyrenne.desktop.applyNetworkPreferences()
                },
                enabled = editHost.isNotBlank()
            ) {
                Text("Apply Proxy")
            }
        }
    }
}

/** Curated content country list (ISO 3166-1 alpha-2). Shared with OnboardingScreen. */
internal val contentCountries = listOf(
    "system" to "System default",
    "US" to "United States",
    "GB" to "United Kingdom",
    "CA" to "Canada",
    "AU" to "Australia",
    "DE" to "Germany",
    "FR" to "France",
    "ES" to "Spain",
    "IT" to "Italy",
    "NL" to "Netherlands",
    "PL" to "Poland",
    "PT" to "Portugal",
    "BR" to "Brazil",
    "MX" to "Mexico",
    "AR" to "Argentina",
    "JP" to "Japan",
    "KR" to "South Korea",
    "IN" to "India",
    "ID" to "Indonesia",
    "TR" to "Turkey",
    "RU" to "Russia",
    "UA" to "Ukraine",
    "SE" to "Sweden",
    "NO" to "Norway",
    "FI" to "Finland",
    "DK" to "Denmark",
    "CZ" to "Czechia",
    "SA" to "Saudi Arabia",
    "AE" to "United Arab Emirates",
    "EG" to "Egypt",
    "ZA" to "South Africa"
)

/** Curated content language list (ISO 639-1). Shared with OnboardingScreen. */
internal val contentLanguages = listOf(
    "system" to "System default",
    "en" to "English",
    "de" to "Deutsch",
    "fr" to "Français",
    "es" to "Español",
    "it" to "Italiano",
    "pt" to "Português",
    "nl" to "Nederlands",
    "pl" to "Polski",
    "tr" to "Türkçe",
    "ru" to "Русский",
    "uk" to "Українська",
    "ar" to "العربية",
    "ja" to "日本語",
    "ko" to "한국어",
    "zh" to "中文",
    "hi" to "हिन्दी",
    "id" to "Bahasa Indonesia",
    "sv" to "Svenska",
    "cs" to "Čeština"
)
