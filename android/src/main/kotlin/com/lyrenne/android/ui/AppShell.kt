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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Splitscreen
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.lyrenne.android.R
import com.lyrenne.android.hardware.DeviceProfile
import com.lyrenne.android.hardware.FoldState
import com.lyrenne.android.hardware.Posture
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.ui.player.PlayerCard
import com.lyrenne.android.ui.player.PlayerTab
import com.lyrenne.android.ui.player.NowPlayingScreen
import com.lyrenne.android.ui.screens.CollectionScreen
import com.lyrenne.android.ui.screens.HomeScreen
import com.lyrenne.android.ui.screens.LibraryScreen
import com.lyrenne.android.ui.screens.SearchScreen
import com.lyrenne.android.ui.settings.SettingsScreen
import com.lyrenne.android.ui.components.LocalGlow
import com.lyrenne.android.ui.components.PAGE_FRAME_MS
import com.lyrenne.android.ui.components.PLAYER_FRAME_MS
import com.lyrenne.android.ui.components.PageGlow
import com.lyrenne.android.ui.components.floatingGlass
import com.lyrenne.android.ui.components.glass
import com.lyrenne.android.ui.components.holdStill
import com.lyrenne.android.ui.components.rememberGlow
import com.lyrenne.android.ui.components.rememberGlowClock
import com.lyrenne.android.ui.theme.LyrenneTokens
import com.lyrenne.android.ui.theme.rememberArtHues

enum class Tab(val label: String, val on: ImageVector, val off: ImageVector) {
    Home("Home", Icons.Rounded.Home, Icons.Outlined.Home),
    Search("Search", Icons.Rounded.Search, Icons.Outlined.Search),
    Library("Library", Icons.Rounded.LibraryMusic, Icons.Outlined.LibraryMusic),
}

/** Full pages opened over the tabs. */
enum class Page { Settings, Equalizer }

/**
 * The buttons at the right end of each screen's title row: Other screen (when there is one) and
 * Settings. Screens draw it in their own header, so it sits with the title instead of floating
 * over content.
 */
val LocalHeaderActions = staticCompositionLocalOf<@Composable () -> Unit> { {} }

/** Layout family, picked from the window size, never from the device name. */
enum class ShellLayout { Phone, Landscape, Fold, Tablet }

/**
 * [centralFold]: the window has a hinge near its middle ([com.lyrenne.android.hardware.foldStateOf]).
 * It is what tells an unfolded foldable from a Thor's bottom screen, which is nearly the same size.
 * A near-square window taller than wide counts without one, for foldables that report no hinge.
 */
fun shellLayoutFor(widthDp: Float, heightDp: Float, centralFold: Boolean = false): ShellLayout = when {
    centralFold && widthDp >= 640f && heightDp >= 600f -> ShellLayout.Fold
    widthDp >= 1000f && heightDp >= 600f -> ShellLayout.Tablet
    widthDp > heightDp && widthDp >= 600f -> ShellLayout.Landscape
    widthDp >= 640f && heightDp <= widthDp * 1.25f -> ShellLayout.Fold
    else -> ShellLayout.Phone
}

/** The layout to browse in while half folded: one with a player card, since the hinge would cut the pane in two. */
fun ShellLayout.inTabletop(widthDp: Float, heightDp: Float): ShellLayout = when (this) {
    ShellLayout.Fold, ShellLayout.Tablet -> if (widthDp > heightDp) ShellLayout.Landscape else ShellLayout.Phone
    else -> this
}

/**
 * The app frame from design/LYRENNE_LOOK.md "Navigation shell".
 * - Phone: tabs at the bottom, mini player floating above them, Now Playing sliding up.
 * - Landscape (a handheld's top screen, Lyrenne opened on a Thor's bottom screen): a rail on the
 *   left and the mini player docked under the content, so nothing stacks across a short screen;
 *   Now Playing opens full screen in its side-by-side form.
 * - Fold (an unfolded book-style foldable): the phone's pages and tabs on the left half, Now
 *   Playing permanently on the right, split at the hinge so nothing sits across it.
 * - Tablet: rail, content, and Now Playing as a permanent right pane.
 *
 * Half folding the device like a laptop opens Now Playing split at the hinge, and opening it flat
 * again goes back to where the listener was.
 */
@Composable
fun AppShell(
    signedIn: Boolean,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onSecondScreen: ((Int) -> Unit)?,
    equalizer: @Composable (onBack: () -> Unit) -> Unit,
    mixSheet: @Composable (onDismiss: () -> Unit) -> Unit,
    fold: FoldState = FoldState(),
) {
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    val stack = remember { mutableStateListOf<Item.Collection>() }
    var page by rememberSaveable { mutableStateOf<Page?>(null) }
    var playerOpen by rememberSaveable { mutableStateOf(false) }
    var playerTab by rememberSaveable { mutableStateOf<PlayerTab?>(null) }
    // The card folds to a one-line ticker while a list scrolls down, and comes back on the way up
    var cardFolded by rememberSaveable { mutableStateOf(false) }
    val foldOnScroll = remember {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                if (available.y < -6f) cardFolded = true else if (available.y > 12f) cardFolded = false
                return androidx.compose.ui.geometry.Offset.Zero
            }
        }
    }
    val openPlayer: (PlayerTab?) -> Unit = { playerTab = it; playerOpen = true }
    var mixOpen by rememberSaveable { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<com.lyrenne.android.playback.Track?>(null) }
    var playlistFor by remember { mutableStateOf<com.lyrenne.android.playback.Track?>(null) }
    // Only what the shell needs: the player reports its position five times a second, and reading
    // the whole of it here redrew the shell each time
    val player = PlayerHub.state.collectAsState()
    val hasTrack by remember { androidx.compose.runtime.derivedStateOf { player.value.track != null } }
    val playing by remember { androidx.compose.runtime.derivedStateOf { player.value.isPlaying } }
    val artUrl by remember { androidx.compose.runtime.derivedStateOf { player.value.track?.artUrl } }
    val tabletop = fold.posture as? Posture.Tabletop
    val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val density = androidx.compose.ui.platform.LocalDensity.current
    val layout = with(density) {
        val w = window.width.toDp().value
        val h = window.height.toDp().value
        val open = shellLayoutFor(w, h, fold.hinge != null)
        if (tabletop != null) open.inTabletop(w, h) else open
    }
    // Where the player is a permanent pane it never also slides over the page. playerOpen is kept,
    // so a player opened on the cover screen is still open when the device is folded shut again
    val hasPane = layout == ShellLayout.Fold || layout == ShellLayout.Tablet
    val playerUp = playerOpen && hasTrack && !hasPane
    var openedByFold by rememberSaveable { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(tabletop != null) {
        if (tabletop != null) {
            if (hasTrack && !playerOpen) { playerTab = null; playerOpen = true; openedByFold = true }
        } else if (openedByFold) { playerOpen = false; openedByFold = false }
    }
    val device by DeviceProfile.current.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    // A like YouTube refused is said once, not left in a field nobody reads
    androidx.compose.runtime.LaunchedEffect(Unit) {
        com.lyrenne.android.library.Likes.lastError.collect { e ->
            if (e != null) { android.widget.Toast.makeText(context, e, android.widget.Toast.LENGTH_LONG).show(); com.lyrenne.android.library.Likes.clearError() }
        }
    }
    // A dead sign-in looks like broken downloads and refused songs, so it is said out loud
    androidx.compose.runtime.LaunchedEffect(Unit) {
        com.lyrenne.android.auth.Session.expired.collect { dead ->
            if (dead) android.widget.Toast.makeText(context, com.lyrenne.android.download.Downloads.EXPIRED, android.widget.Toast.LENGTH_LONG).show()
        }
    }
    // The display this window is on. Lyrenne opened on a Thor's bottom screen is on the extra
    // display itself, and "move to the other screen" there would target its own screen
    val ownDisplay = androidx.compose.ui.platform.LocalView.current.display?.displayId ?: android.view.Display.DEFAULT_DISPLAY
    val extra = device.extraDisplays.firstOrNull { it.id != ownDisplay }?.takeIf { ownDisplay == android.view.Display.DEFAULT_DISPLAY }

    BackHandler(enabled = page != null && !playerUp) { page = if (page == Page.Equalizer) Page.Settings else null }
    BackHandler(enabled = page == null && stack.isNotEmpty() && !playerUp) { stack.removeAt(stack.lastIndex) }

    val headerActions: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (extra != null && onSecondScreen != null) {
                OtherScreenButton(otherScreenLabel(device.isSmallerThanMain(extra), device.isDualScreenHandheld)) { onSecondScreen(extra.id) }
            }
            IconButton(onClick = { page = Page.Settings }) {
                Icon(Icons.Rounded.Settings, "Settings", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    // Each screen keeps its saved state (scroll position, chosen pills) while it is off screen,
    // so Back and tab switches land where the user left instead of at the top
    val saved = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val latestPages by androidx.compose.runtime.rememberUpdatedState<@Composable (Modifier) -> Unit> { m ->
        Box(m) {
            AnimatedContent(Triple(page, stack.lastOrNull()?.let { stack.size to it }, tab), transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(90)) }, label = "page") { (p, depthTop, t) ->
                val top = depthTop?.second
                val key = when {
                    p != null -> "page:$p"
                    depthTop != null -> "stack:${depthTop.first}:${depthTop.second.id}"
                    else -> "tab:$t"
                }
                saved.SaveableStateProvider(key) { when {
                    p == Page.Settings -> SettingsScreen(
                        signedIn = signedIn,
                        onBack = { page = null },
                        onSignIn = onSignIn,
                        onSignOut = onSignOut,
                        onEqualizer = { page = Page.Equalizer },
                        onMix = { mixOpen = true },
                    )
                    p == Page.Equalizer -> equalizer { page = Page.Settings }
                    top != null -> CollectionScreen(top) { stack += it }
                    t == Tab.Home -> HomeScreen(signedIn, onSignIn, onMix = { mixOpen = true }) { stack += it }
                    t == Tab.Search -> SearchScreen { stack += it }
                    else -> LibraryScreen(signedIn, onSignIn) { stack += it }
                } }
            }
        }
    }
    // Moved, not rebuilt, when the layout changes: folding or turning the device mid-search would
    // otherwise empty the search box and send every list back to the top
    val pages = remember { androidx.compose.runtime.movableContentOf<Modifier> { m -> latestPages(m) } }
    val select: (Tab) -> Unit = { tab = it; stack.clear(); page = null }

    // One clock for everything that moves with the music. The full player covers the page, so the
    // glow behind it stops being drawn once it is all the way up
    val sheet = remember { androidx.compose.animation.core.MutableTransitionState(playerUp) }
    sheet.targetState = playerUp
    val covered = sheet.isIdle && sheet.currentState
    val glow = rememberGlow(
        rememberArtHues(artUrl),
        rememberGlowClock(playing && !holdStill(), if (playerUp) PLAYER_FRAME_MS else PAGE_FRAME_MS),
    )
    val background = MaterialTheme.colorScheme.background

    CompositionLocalProvider(
        LocalGlow provides glow,
        LocalHeaderActions provides headerActions,
        com.lyrenne.android.ui.components.LocalSongMenu provides { menuFor = it },
    ) {
        PageGlow(glow, background, visible = !covered, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize()) {
            when (layout) {
                ShellLayout.Fold -> Row(Modifier.fillMaxSize()) {
                    // A flat hinge running the other way (the device turned on its side) is no
                    // reason to move the split off the middle
                    val hinge = fold.hinge?.takeIf { !it.horizontal }
                    val left = with(density) { (hinge?.left ?: (window.width / 2)).toDp() }
                    val gap = with(density) { ((hinge?.right ?: 0) - (hinge?.left ?: 0)).toDp() }
                    Column(if (hasTrack) Modifier.width(left).fillMaxHeight().consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.End)) else Modifier.fillMaxSize()) {
                        pages(Modifier.weight(1f).fillMaxWidth())
                        BottomBar(tab, select)
                    }
                    if (hasTrack) {
                        Spacer(Modifier.width(gap))
                        NowPlayingScreen(
                            onClose = {}, pane = true, wideLyrics = false,
                            modifier = Modifier.weight(1f).fillMaxHeight().consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start)),
                        )
                    }
                }
                ShellLayout.Tablet -> Row(Modifier.fillMaxSize()) {
                    Rail(tab, select)
                    pages(Modifier.weight(0.6f).fillMaxHeight())
                    if (hasTrack) NowPlayingScreen(onClose = {}, modifier = Modifier.weight(0.4f).fillMaxHeight(), pane = true)
                }
                ShellLayout.Landscape -> Row(Modifier.fillMaxSize()) {
                    Rail(tab, select)
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        pages(Modifier.weight(1f).fillMaxWidth().nestedScroll(foldOnScroll))
                        PlayerCard(cardFolded, { cardFolded = it }, openPlayer, Modifier.navigationBarsPadding().padding(8.dp))
                    }
                }
                ShellLayout.Phone -> {
                    pages(Modifier.fillMaxSize().nestedScroll(foldOnScroll))
                    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                        PlayerCard(cardFolded, { cardFolded = it }, openPlayer, Modifier.padding(horizontal = 8.dp, vertical = 8.dp))
                        BottomBar(tab, select)
                    }
                }
            }
            AnimatedVisibility(
                sheet,
                enter = slideInVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) { it } + fadeIn(),
                exit = slideOutVertically(spring(dampingRatio = 1f, stiffness = Spring.StiffnessMedium)) { it } + fadeOut(),
            ) {
                NowPlayingScreen(onClose = { playerOpen = false; openedByFold = false }, startTab = playerTab, tabletop = tabletop)
            }
            if (mixOpen) mixSheet { mixOpen = false }
            menuFor?.let { t ->
                com.lyrenne.android.ui.components.SongMenuSheet(t, signedIn, onDismiss = { menuFor = null }, onAddToPlaylist = { menuFor = null; playlistFor = it })
            }
            playlistFor?.let { t -> com.lyrenne.android.ui.components.AddToPlaylistSheet(t, onDismiss = { playlistFor = null }) }
        }
    }
}

@Composable
private fun BottomBar(selected: Tab, onSelect: (Tab) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .floatingGlass(androidx.compose.ui.graphics.RectangleShape, MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.surfaceContainerLow.glass())
            .navigationBarsPadding().height(LyrenneTokens.barHeight),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tab.entries.forEach { t -> NavItem(t, t == selected) { onSelect(t) } }
    }
}

@Composable
private fun Rail(selected: Tab, onSelect: (Tab) -> Unit) {
    Column(
        Modifier.width(80.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainerLowest.glass()).statusBarsPadding().padding(top = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Icon(painterResource(R.drawable.ic_stat_lyrenne), "Lyrenne", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
        Tab.entries.forEach { t -> NavItem(t, t == selected) { onSelect(t) } }
    }
}

@Composable
private fun NavItem(tab: Tab, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.clip(CircleShape).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Library carries how many songs are still downloading, so it is known without opening it
        val downloading = if (tab == Tab.Library) com.lyrenne.android.download.Downloads.active.collectAsState().value
            .count { it.value.status !is com.lyrenne.android.download.DownloadStatus.Failed } else 0
        Box {
        Box(
            Modifier.clip(CircleShape)
                .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0f))
                .padding(horizontal = 18.dp, vertical = 4.dp)
        ) {
            Icon(
                if (selected) tab.on else tab.off, if (downloading > 0) "${tab.label}, $downloading downloading" else tab.label,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        }
            if (downloading > 0) Text(
                if (downloading > 99) "99+" else "$downloading",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.align(Alignment.TopEnd).offset(x = (-6).dp, y = (-4).dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary).padding(horizontal = 5.dp),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            tab.label, style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Which screen the header button sends Lyrenne to, in words. A television icon alone read as
 * casting (AirPlay, Chromecast), not as "the other screen of this handheld".
 */
fun otherScreenLabel(extraIsSmaller: Boolean, dualScreenHandheld: Boolean): String = when {
    // The Thor: the extra panel is the small one under the main screen
    extraIsSmaller -> "Bottom screen"
    // Pocket DS, Retroid Duo and the add-on: the big extra panel sits above
    dualScreenHandheld -> "Top screen"
    else -> "Other screen"
}

/** The labelled pill in the header that moves Lyrenne onto a handheld's other screen. */
@Composable
private fun OtherScreenButton(label: String, onClick: () -> Unit) {
    Row(
        Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer)
            .clickable(onClickLabel = "Move Lyrenne to the $label".lowercase().replaceFirstChar { it.uppercase() }, onClick = onClick)
            .padding(start = 10.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Splitscreen, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
}
