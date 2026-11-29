package com.lyrenne.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.lyrenne.android.hardware.DeviceProfile
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.ui.player.MiniPlayer
import com.lyrenne.android.ui.player.NowPlayingScreen
import com.lyrenne.android.ui.screens.CollectionScreen
import com.lyrenne.android.ui.screens.HomeScreen
import com.lyrenne.android.ui.screens.LibraryScreen
import com.lyrenne.android.ui.screens.SearchScreen
import com.lyrenne.android.ui.theme.LyrenneTokens

enum class Tab(val label: String, val on: ImageVector, val off: ImageVector) {
    Home("Home", Icons.Rounded.Home, Icons.Outlined.Home),
    Search("Search", Icons.Rounded.Search, Icons.Outlined.Search),
    Library("Library", Icons.Rounded.LibraryMusic, Icons.Outlined.LibraryMusic),
}

/**
 * The app frame from design/LYRENNE_LOOK.md "Navigation shell". Phone: tabs at the bottom, the
 * mini player floating above them, Now Playing sliding up over everything. Wide (840 dp and up,
 * which includes a landscape handheld and an open foldable): a rail on the left and Now Playing
 * as a permanent right pane.
 */
@Composable
fun AppShell(signedIn: Boolean, onSignIn: () -> Unit, onSecondScreen: ((Int) -> Unit)?) {
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    val stack = remember { mutableStateListOf<Item.Collection>() }
    var playerOpen by rememberSaveable { mutableStateOf(false) }
    val hasTrack = PlayerHub.state.collectAsState().value.track != null
    val device by DeviceProfile.current.collectAsState()
    val extra = device.extraDisplays.firstOrNull()?.id

    BackHandler(enabled = stack.isNotEmpty() && !playerOpen) { stack.removeAt(stack.lastIndex) }

    val wideContent: @Composable (Modifier, Boolean) -> Unit = { m, wide ->
        Box(m) {
            AnimatedContent(stack.lastOrNull() to tab, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) }, label = "page") { (top, t) ->
                when {
                    top != null -> CollectionScreen(top)
                    t == Tab.Home -> HomeScreen(signedIn, onSignIn) { stack += it }
                    t == Tab.Search -> SearchScreen { stack += it }
                    else -> LibraryScreen(signedIn, onSignIn) { stack += it }
                }
            }
            // Phone: a pill over the bottom right, clear of every header. Wide: it lives in the rail
            if (!wide && extra != null && onSecondScreen != null) {
                SecondScreenButton(
                    Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = if (hasTrack) 176.dp else 104.dp)
                ) { onSecondScreen(extra) }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (maxWidth >= LyrenneTokens.wideBreakpoint) {
            Row(Modifier.fillMaxSize()) {
                Rail(tab, onSecondScreen = if (extra != null && onSecondScreen != null) ({ onSecondScreen(extra) }) else null) { tab = it; stack.clear() }
                wideContent(Modifier.weight(0.6f).fillMaxHeight(), true)
                if (hasTrack) NowPlayingScreen(onClose = {}, modifier = Modifier.weight(0.4f).fillMaxHeight(), pane = true)
            }
        } else {
            wideContent(Modifier.fillMaxSize(), false)
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                MiniPlayer(onOpen = { playerOpen = true }, modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp))
                BottomBar(tab) { tab = it; stack.clear() }
            }
            AnimatedVisibility(
                playerOpen && hasTrack,
                enter = slideInVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) { it } + fadeIn(),
                exit = slideOutVertically(spring(dampingRatio = 1f, stiffness = Spring.StiffnessMedium)) { it } + fadeOut(),
            ) {
                NowPlayingScreen(onClose = { playerOpen = false })
            }
        }
    }
}

@Composable
private fun BottomBar(selected: Tab, onSelect: (Tab) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.94f))
            .navigationBarsPadding().height(LyrenneTokens.barHeight),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tab.entries.forEach { t -> NavItem(t, t == selected) { onSelect(t) } }
    }
}

@Composable
private fun Rail(selected: Tab, onSecondScreen: (() -> Unit)?, onSelect: (Tab) -> Unit) {
    Column(
        Modifier.width(80.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainerLow).statusBarsPadding().padding(top = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Text("L", style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.primary)
        Tab.entries.forEach { t -> NavItem(t, t == selected) { onSelect(t) } }
        if (onSecondScreen != null) {
            Spacer(Modifier.weight(1f))
            Column(
                Modifier.clip(CircleShape).clickable(onClick = onSecondScreen).padding(8.dp).navigationBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Rounded.Tv, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                Spacer(Modifier.height(4.dp))
                Text("Other\nscreen", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}

@Composable
private fun NavItem(tab: Tab, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.clip(CircleShape).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.clip(CircleShape)
                .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0f))
                .padding(horizontal = 18.dp, vertical = 4.dp)
        ) {
            Icon(
                if (selected) tab.on else tab.off, tab.label,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            tab.label, style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SecondScreenButton(modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Tv, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Other screen", style = MaterialTheme.typography.labelLarge)
    }
}
