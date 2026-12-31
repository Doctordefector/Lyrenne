package com.lyrenne.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lyrenne.android.library.PlaylistCovers
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.playback.Track
import com.lyrenne.android.ui.Catalog
import com.lyrenne.android.ui.CollectionPage
import com.lyrenne.android.ui.Item
import com.lyrenne.android.ui.PlaySource
import com.lyrenne.android.ui.Shelf
import com.lyrenne.android.ui.components.Art
import com.lyrenne.android.ui.components.MediaTile
import com.lyrenne.android.ui.components.Pill
import com.lyrenne.android.ui.components.QuickTile
import com.lyrenne.android.ui.components.SectionTitle
import com.lyrenne.android.ui.components.Skeleton
import com.lyrenne.android.ui.components.SongRow
import com.lyrenne.android.ui.components.formatTime
import com.lyrenne.android.ui.components.glass
import com.lyrenne.android.ui.theme.LyrenneTokens
import com.lyrenne.android.ui.theme.TintSurface
import com.lyrenne.android.ui.theme.animatedTint
import com.lyrenne.android.settings.Prefs
import com.lyrenne.android.ui.theme.rememberArtHues
import com.metrolist.innertube.YouTube
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.time.LocalTime

/** Space under every list so the last row clears the mini player and bottom bar. */
val BottomClearance = 220.dp

/** A feed older than this is fetched again when Home comes back into view. */
private const val HOME_MAX_AGE_MS = 30 * 60_000L

@Composable
private fun playingId(): String? = PlayerHub.state.collectAsState().value.track?.id

private fun playSong(shelfItems: List<Item>, item: Item.Song, from: String) {
    val queue = shelfItems.filterIsInstance<Item.Song>().map { it.track }
    PlaySource.play(queue, queue.indexOfFirst { it.id == item.track.id }.coerceAtLeast(0), from)
}

fun greeting(hour: Int = LocalTime.now().hour) = when (hour) {
    in 5..11 -> "Good morning"
    in 12..17 -> "Good afternoon"
    in 18..22 -> "Good evening"
    else -> "Up late"
}

// ---------------------------------------------------------------- Home

@Composable
fun HomeScreen(signedIn: Boolean, onSignIn: () -> Unit, onMix: () -> Unit, onOpen: (Item.Collection) -> Unit) {
    var chip by rememberSaveable { mutableStateOf<String?>(null) }
    val homeKey = "home:$signedIn:$chip"
    var home by remember { mutableStateOf(Catalog.cached<Catalog.Home>(homeKey, HOME_MAX_AGE_MS)) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(chip, signedIn) {
        error = null
        // Coming back to Home shows the feed it left, not a skeleton and a reshuffled refetch
        Catalog.cached<Catalog.Home>(homeKey, HOME_MAX_AGE_MS)?.let { home = it; return@LaunchedEffect }
        val params = home?.chips?.firstOrNull { it.title == chip }?.endpoint?.params
        Catalog.home(params).onSuccess { home = it; Catalog.keep(homeKey, it) }.onFailure { error = it.message }
    }
    val playing = playingId()
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    // YouTube sends the feed in pages: fetch the next one as the end comes into view, up to six
    var pages by remember(chip, signedIn) { mutableStateOf(1) }
    val nearEnd by remember { androidx.compose.runtime.derivedStateOf { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= list.layoutInfo.totalItemsCount - 3 } == true } }
    LaunchedEffect(nearEnd, home?.continuation) {
        val h = home ?: return@LaunchedEffect
        if (nearEnd && h.continuation != null && pages < 6) {
            Catalog.homeMore(h).onSuccess { home = it; pages++; Catalog.keep(homeKey, it) }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = BottomClearance)) {
        item {
            // Buttons on a slim row of their own, so the greeting always has the full width
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(start = LyrenneTokens.gutter, end = 4.dp, top = 4.dp, bottom = 12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    // Mix is a button here, not a card: Home belongs to the music (the desktop does the same)
                    if (signedIn) {
                        Row(
                            Modifier.clip(CircleShape).clickable(onClick = onMix).padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Mix", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    if (!signedIn) {
                        Text(
                            "Sign in", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clip(CircleShape).clickable(onClick = onSignIn).padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                    com.lyrenne.android.ui.LocalHeaderActions.current()
                }
                Text(greeting(), style = MaterialTheme.typography.displayMedium)
            }
        }
        item { com.lyrenne.android.update.UpdateBanner() }
        val h = home
        if (h != null && h.chips.isNotEmpty()) {
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = LyrenneTokens.gutter),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(bottom = 20.dp),
                ) {
                    items(h.chips) { c -> Pill(c.title, chip == c.title) { chip = if (chip == c.title) null else c.title } }
                }
            }
        }
        when {
            h == null && error != null -> item { Message("Home did not load. ${error.orEmpty()}") }
            h == null -> item { HomeSkeleton() }
            else -> {
                h.shelves.forEachIndexed { i, shelf ->
                    item(key = "shelf$i${shelf.title}") {
                        if (i == 0 && shelf.items.any { it is Item.Song }) QuickGrid(shelf, playing, onOpen)
                        else ShelfRow(shelf, playing, onOpen)
                        Spacer(Modifier.height(LyrenneTokens.sectionGap))
                    }
                }
                item(key = "footer") { MadeBy(loadingMore = h.continuation != null && pages < 6) }
            }
        }
    }
}

/** The end of the feed: a lyre, and who made it. */
@Composable
fun MadeBy(loadingMore: Boolean = false) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (loadingMore) {
            Skeleton(Modifier.padding(horizontal = LyrenneTokens.gutter).fillMaxWidth().height(LyrenneTokens.tileWidth))
            Spacer(Modifier.height(24.dp))
        }
        Icon(
            androidx.compose.ui.res.painterResource(com.lyrenne.android.R.drawable.ic_stat_lyrenne), null,
            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f), modifier = Modifier.size(28.dp),
        )
        Spacer(Modifier.height(8.dp))
        Text("Made by Andrei with love", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun QuickGrid(shelf: Shelf, playing: String?, onOpen: (Item.Collection) -> Unit) {
    SectionTitle(shelf.title)
    Spacer(Modifier.height(12.dp))
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
    // Two columns on a phone, four on a landscape handheld or tablet, so tiles never balloon
    val columns = if (maxWidth >= 600.dp) 4 else 2
    val tiles = shelf.items.take(8)
    Column(Modifier.padding(horizontal = LyrenneTokens.gutter), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.chunked(columns).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { item ->
                    val menu = com.lyrenne.android.ui.components.LocalSongMenu.current
                    QuickTile(
                        item.title, item.artUrl, playing != null && (item as? Item.Song)?.track?.id == playing,
                        onClick = { open(item, shelf, onOpen) },
                        modifier = Modifier.weight(1f),
                        onLongClick = (item as? Item.Song)?.let { s -> { menu(s.track) } },
                    )
                }
                repeat(columns - pair.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    }
}

@Composable
internal fun ShelfRow(shelf: Shelf, playing: String?, onOpen: (Item.Collection) -> Unit) {
    SectionTitle(shelf.title)
    Spacer(Modifier.height(12.dp))
    val menu = com.lyrenne.android.ui.components.LocalSongMenu.current
    LazyRow(contentPadding = PaddingValues(horizontal = LyrenneTokens.gutter), horizontalArrangement = Arrangement.spacedBy(LyrenneTokens.shelfGap)) {
        items(shelf.items) { item ->
            MediaTile(
                item.title, item.subtitle, item.artUrl,
                round = (item as? Item.Collection)?.kind == Item.Kind.Artist,
                onClick = { open(item, shelf, onOpen) },
                onLongClick = (item as? Item.Song)?.let { s -> { menu(s.track) } },
            )
        }
    }
}

private fun open(item: Item, shelf: Shelf, onOpen: (Item.Collection) -> Unit) = when (item) {
    is Item.Song -> playSong(shelf.items, item, shelf.title)
    is Item.Collection -> onOpen(item)
}

@Composable
private fun HomeSkeleton() {
    Column(Modifier.padding(horizontal = LyrenneTokens.gutter), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Skeleton(Modifier.width(180.dp).height(26.dp))
        repeat(4) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Skeleton(Modifier.weight(1f).height(LyrenneTokens.rowHeight))
                Skeleton(Modifier.weight(1f).height(LyrenneTokens.rowHeight))
            }
        }
        Spacer(Modifier.height(20.dp))
        Skeleton(Modifier.width(140.dp).height(26.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(LyrenneTokens.shelfGap)) {
            repeat(3) { Skeleton(Modifier.size(LyrenneTokens.tileWidth)) }
        }
    }
}

@Composable
fun Message(text: String) {
    Text(
        text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(32.dp),
    )
}

// ---------------------------------------------------------------- Search

private enum class Filter(val label: String) { Songs("Songs"), Albums("Albums"), Artists("Artists"), Playlists("Playlists") }

@Composable
fun SearchScreen(onOpen: (Item.Collection) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    // The field's own value, so text set from code (a suggestion) puts the cursor at its end
    var field by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(query, androidx.compose.ui.text.TextRange(query.length))) }
    LaunchedEffect(query) { if (field.text != query) field = androidx.compose.ui.text.input.TextFieldValue(query, androidx.compose.ui.text.TextRange(query.length)) }
    var filter by rememberSaveable { mutableStateOf(Filter.Songs) }
    // The query the results belong to; while the field differs, suggestions show instead
    var searched by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf(Catalog.cached<List<Item>>("search:$filter:$searched")) }
    var status by remember { mutableStateOf<String?>(null) }
    val historyText by com.lyrenne.android.settings.Prefs.searchHistory.flow.collectAsState()
    val recent = com.lyrenne.android.library.SearchHistory.decode(historyText)
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    val scope = rememberCoroutineScope()
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    /** Loads [q]. A cancelled load (the next letter) comes back as a failure and must change nothing. */
    suspend fun load(q: String, typing: Boolean) {
        val key = "search:$filter:$q"
        val found = Catalog.cached<List<Item>>(key)?.let { Result.success(it) } ?: Catalog.search(
            q,
            when (filter) {
                Filter.Songs -> YouTube.SearchFilter.FILTER_SONG
                Filter.Albums -> YouTube.SearchFilter.FILTER_ALBUM
                Filter.Artists -> YouTube.SearchFilter.FILTER_ARTIST
                Filter.Playlists -> YouTube.SearchFilter.FILTER_COMMUNITY_PLAYLIST
            },
        )
        currentCoroutineContext().ensureActive()
        found.onSuccess { results = it; Catalog.keep(key, it); status = if (it.isEmpty()) "Nothing found" else null }
            // While typing, the next letter asks again; what is on screen stays
            .onFailure { if (!typing) { results = null; status = "Search failed. ${it.message.orEmpty()}" } }
    }
    // Results and suggestions while typing (desktop issue #38), once the typing pauses: one request
    // per pause, not per letter, because YouTube blocks bursts of searches
    LaunchedEffect(query) {
        if (query.isBlank()) { suggestions = emptyList(); results = null; status = null; searched = ""; return@LaunchedEffect }
        if (query == searched || query.trim().length < 2) { suggestions = emptyList(); return@LaunchedEffect }
        kotlinx.coroutines.delay(300)
        launch {
            val found = Catalog.suggestions(query)
            ensureActive()
            found.onSuccess { suggestions = it.filterNot { s -> s.equals(query.trim(), ignoreCase = true) }.take(2) }.onFailure { timber.log.Timber.w("Suggestions failed: ${it.message}") }
        }
        load(query, typing = true)
    }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun run(q: String = query) {
        if (q.isBlank()) return
        query = q
        searched = q
        suggestions = emptyList()
        keyboard?.hide()
        com.lyrenne.android.library.SearchHistory.record(q)
        status = null
        job?.cancel()
        job = scope.launch { load(q, typing = false) }
    }
    /** A result opened while still typing: that search is worth remembering too. */
    fun picked() {
        keyboard?.hide()
        if (query != searched) { searched = query; suggestions = emptyList(); com.lyrenne.android.library.SearchHistory.record(query) }
    }
    LaunchedEffect(filter) { if (query.isNotBlank()) run() }
    val playing = playingId()
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TitleRow("Search")
        Row(
            Modifier.padding(horizontal = LyrenneTokens.gutter).fillMaxWidth().height(52.dp)
                .clip(RoundedCornerShape(LyrenneTokens.radiusField)).background(MaterialTheme.colorScheme.surfaceContainerHigh.glass())
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text("Songs, artists, lyrics you half remember", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                BasicTextField(
                    field, { field = it; query = it.text },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { run() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = LyrenneTokens.gutter, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(Filter.entries) { f -> Pill(f.label, filter == f) { filter = f } }
        }
        val r = results
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = BottomClearance)) {
            if (suggestions.isNotEmpty() && query != searched) {
                items(suggestions) { s -> SuggestionRow(s, onPick = { run(s) }, onFill = { query = "$s " }) }
            }
            if (r == null && status == null && recent.isNotEmpty() && query.isBlank()) {
                item { SectionTitle("Recent searches", Modifier.padding(top = 4.dp, bottom = 4.dp)) }
                items(recent, key = { "recent$it" }) { q -> RecentRow(q, onPick = { run(q) }, onForget = { com.lyrenne.android.library.SearchHistory.remove(q) }) }
            }
            status?.let { item { Message(it) } }
            if (r != null) {
                items(r) { item ->
                    when (item) {
                        is Item.Song -> com.lyrenne.android.ui.components.TrackRow(item.track, item.track.id == playing,
                            onClick = { picked(); PlaySource.play(listOf(item.track), 0, "Search") },
                            trailing = item.track.durationMs.takeIf { it > 0 }?.let(::formatTime))
                        is Item.Collection -> CollectionRow(item) { picked(); onOpen(item) }
                    }
                }
            }
        }
    }
}

/** A recent search: tap searches it again, the cross forgets it. */
@Composable
private fun RecentRow(text: String, onPick: () -> Unit, onForget: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(52.dp).clickable(onClick = onPick).padding(start = LyrenneTokens.gutter, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.History, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(16.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, modifier = Modifier.weight(1f))
        IconButton(onClick = onForget) {
            Icon(Icons.Rounded.Close, "Forget this search", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}

/** A suggestion while typing: tap searches it, the arrow puts it in the field to keep typing. */
@Composable
private fun SuggestionRow(text: String, onPick: () -> Unit, onFill: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(52.dp).clickable(onClick = onPick).padding(start = LyrenneTokens.gutter, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(16.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, modifier = Modifier.weight(1f))
        IconButton(onClick = onFill) {
            Icon(Icons.Rounded.NorthWest, "Use this and keep typing", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun CollectionRow(item: Item.Collection, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(72.dp).clickable(onClick = onClick).padding(horizontal = LyrenneTokens.gutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Art(item.artUrl, Modifier.size(56.dp), if (item.kind == Item.Kind.Artist) CircleShape else RoundedCornerShape(LyrenneTokens.radiusSmall))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            Text(listOfNotNull(item.kind.name, item.subtitle).joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

// ---------------------------------------------------------------- Library

private enum class LibTab(val label: String) { Liked("Liked"), Playlists("Playlists"), Albums("Albums"), Artists("Artists"), Downloads("Downloads") }

@Composable
fun LibraryScreen(signedIn: Boolean, onSignIn: () -> Unit, onOpen: (Item.Collection) -> Unit) {
    var tab by rememberSaveable { mutableStateOf(LibTab.Liked) }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TitleRow("Library")
        if (!signedIn) {
            Column(
                Modifier.padding(LyrenneTokens.gutter).fillMaxWidth().clip(RoundedCornerShape(LyrenneTokens.radiusDock))
                    .background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.surfaceContainer.glass())))
                    .padding(24.dp)
            ) {
                Text("Your music, everywhere", style = MaterialTheme.typography.headlineMedium)
                Spacer(Modifier.height(8.dp))
                Text("Sign in to bring your likes, playlists and history, and to play everything.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(20.dp))
                com.lyrenne.android.ui.components.LyrenneButton("Sign in", onSignIn, icon = androidx.compose.material.icons.Icons.Rounded.AccountCircle, primary = true)
            }
            // Songs already on the phone play signed out, so they stay reachable under the card
            val hasDownloads = com.lyrenne.android.download.Downloads.done.collectAsState().value.isNotEmpty() ||
                com.lyrenne.android.download.Downloads.active.collectAsState().value.isNotEmpty()
            if (hasDownloads) DownloadsTab()
            return@Column
        }
        LibraryStatus(onDownloads = { tab = LibTab.Downloads }, onLiked = { tab = LibTab.Liked })
        LazyRow(contentPadding = PaddingValues(horizontal = LyrenneTokens.gutter, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(LibTab.entries) { t -> Pill(t.label, tab == t) { tab = t } }
        }
        when (tab) {
            LibTab.Liked -> CollectionBody(Catalog.likedMusic, header = false)
            LibTab.Playlists -> LibraryPlaylists(onOpen)
            LibTab.Albums -> LibraryGrid("FEmusic_liked_albums", onOpen)
            LibTab.Artists -> LibraryGrid("FEmusic_library_corpus_track_artists", onOpen)
            LibTab.Downloads -> DownloadsTab()
        }
    }
}

private fun syncedText(at: Long): String {
    if (at <= 0) return ""
    val now = System.currentTimeMillis()
    if (now - at < 60_000) return " · synced just now"
    return " · synced " + android.text.format.DateUtils.getRelativeTimeSpanString(at, now, android.text.format.DateUtils.MINUTE_IN_MILLIS).toString().lowercase()
}

/**
 * The library's state in one line under its title: how many liked and when they last synced, what
 * is on the phone, what is still downloading. Each part opens its tab. Answers "is it done?"
 * without opening anything.
 */
@Composable
private fun LibraryStatus(onDownloads: () -> Unit, onLiked: () -> Unit) {
    val liked = com.lyrenne.android.library.Likes.liked.collectAsState().value.size
    val syncedAt = Prefs.likesSyncedAt.flow.collectAsState().value.toLongOrNull() ?: 0L
    val done = com.lyrenne.android.download.Downloads.done.collectAsState().value.size
    val active = com.lyrenne.android.download.Downloads.active.collectAsState().value.values
    val running = active.count { it.status !is com.lyrenne.android.download.DownloadStatus.Failed }
    val failed = active.size - running
    val parts = buildList<Pair<String, () -> Unit>> {
        if (liked > 0) add("$liked liked${syncedText(syncedAt)}" to onLiked)
        if (running > 0) add("$running downloading" to onDownloads)
        if (failed > 0) add("$failed failed" to onDownloads)
        if (done > 0) add("$done on this phone" to onDownloads)
    }
    if (parts.isEmpty()) return
    LazyRow(contentPadding = PaddingValues(horizontal = LyrenneTokens.gutter), horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(bottom = 6.dp)) {
        items(parts.size) { i ->
            val (text, open) = parts[i]
            Text(
                text, style = MaterialTheme.typography.labelMedium,
                color = if (text.endsWith("downloading")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clip(CircleShape).clickable(onClick = open).padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun LibraryPlaylists(onOpen: (Item.Collection) -> Unit) {
    val covers = PlaylistCovers.changed.collectAsState().value
    var list by remember { mutableStateOf(Catalog.cached<List<Item>>("library:playlists")) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        Catalog.libraryPlaylists().onSuccess { list = it; Catalog.keep("library:playlists", it) }.onFailure { if (list == null) error = it.message }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = BottomClearance)) {
        error?.let { item { Message("Playlists did not load. $it") } }
        items(list.orEmpty().filterIsInstance<Item.Collection>()) { c -> CollectionRow(c.copy(artUrl = PlaylistCovers.shown(c.id, c.artUrl, covers))) { onOpen(c) } }
    }
}

// ---------------------------------------------------------------- Collection

@Composable
fun CollectionScreen(item: Item.Collection, onOpen: (Item.Collection) -> Unit = {}) = CollectionBody(item, header = true, onOpen = onOpen)

@Composable
private fun CollectionBody(item: Item.Collection, header: Boolean, onOpen: (Item.Collection) -> Unit = {}) {
    val key = "collection:${item.kind}:${item.id}"
    var page by remember(item.id) { mutableStateOf(Catalog.cached<CollectionPage>(key)) }
    var error by remember(item.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(item.id) {
        val started = System.currentTimeMillis()
        // A page seen before shows at once and is refreshed quietly: only the finished fetch
        // replaces it, so a long playlist never shrinks back to its first hundred mid-scroll
        val seen = page != null
        PlaySource.loadFor(key) {
            Catalog.collection(item) { if (!seen) { page = it; com.lyrenne.android.playback.PlayerHub.growQueue(key, it.songs) } }.onSuccess { p ->
                page = p
                if (!seen) com.lyrenne.android.playback.PlayerHub.growQueue(key, p.songs)
                Catalog.keep(key, p)
                // Liked Music is where the phone learns which songs are liked
                if (item.id == Catalog.likedMusic.id) com.lyrenne.android.library.Likes.syncFrom(p.songs.map { it.id }, started, p.complete)
            }.onFailure { if (page == null) error = it.message }
        }
    }
    val playing = playingId()
    val p = page
    val art = PlaylistCovers.shown(item.id, p?.artUrl ?: item.artUrl, PlaylistCovers.changed.collectAsState().value)
    val hues = rememberArtHues(art)
    val top = animatedTint(hues, TintSurface.Header)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = BottomClearance)) {
        if (header) item {
            Column(
                Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(top, top.copy(alpha = 0f)))).statusBarsPadding().padding(top = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val round = p?.round ?: (item.kind == Item.Kind.Artist)
                Art(art, Modifier.size(220.dp), if (round) CircleShape else RoundedCornerShape(LyrenneTokens.radiusCard))
                Spacer(Modifier.height(20.dp))
                Text(p?.title ?: item.title, style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = LyrenneTokens.gutter))
                Text(p?.subtitle ?: item.subtitle.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                Spacer(Modifier.height(16.dp))
                ActionRow(p, item.title, key) { if (p?.editable == true) com.lyrenne.android.ui.components.PlaylistCoverMenu(item.id, art) }
                Spacer(Modifier.height(8.dp))
            }
        } else if (p != null) item { CompactActions(p, key) }
        error?.let { item { Message("This did not load. $it") } }
        if (p == null && error == null) item { repeat(6) { Skeleton(Modifier.padding(horizontal = LyrenneTokens.gutter, vertical = 6.dp).fillMaxWidth().height(48.dp)) } }
        p?.songsTitle?.takeIf { p.songs.isNotEmpty() }?.let { t -> item { SectionTitle(t, Modifier.padding(top = 8.dp, bottom = 4.dp)) } }
        p?.songs?.let { songs ->
            itemsIndexed(songs) { i, t ->
                com.lyrenne.android.ui.components.TrackRow(t, t.id == playing,
                    onClick = { PlaySource.play(songs, i, p.title, key) },
                    trailing = t.durationMs.takeIf { it > 0 }?.let(::formatTime))
            }
        }
        if (p?.loadingMore == true) item(key = "loadingMore") {
            Row(Modifier.fillMaxWidth().padding(LyrenneTokens.gutter), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), color = MaterialTheme.colorScheme.primary, strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text("Loading the rest, ${p.songs.size} so far", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        p?.shelves?.forEachIndexed { i, shelf ->
            item(key = "artistShelf$i") {
                Spacer(Modifier.height(LyrenneTokens.sectionGap))
                ShelfRow(shelf, playing, onOpen)
            }
        }
    }
}

@Composable
private fun ActionRow(p: CollectionPage?, title: String, source: String, left: Boolean = false, more: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = LyrenneTokens.gutter, vertical = 8.dp),
        horizontalArrangement = if (left) Arrangement.Start else Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val songs: List<Track> = p?.songs.orEmpty()
        if (p?.round != true) {
            com.lyrenne.android.ui.components.CollectionDownloadButton(songs, p?.title ?: title, stillLoading = p?.loadingMore == true)
            Spacer(Modifier.width(8.dp))
        }
        IconButton(onClick = { if (songs.isNotEmpty()) PlaySource.shuffle(songs, p?.title ?: title, source) }, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Rounded.Shuffle, "Shuffle", tint = MaterialTheme.colorScheme.onSurface)
        }
        Spacer(Modifier.width(16.dp))
        Box(
            Modifier.size(56.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary)
                .clickable { if (songs.isNotEmpty()) PlaySource.play(songs, 0, p?.title ?: title, source) },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.PlayArrow, "Play", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(32.dp)) }
        more()
    }
}

/** A screen title with the shell's header buttons (Other screen, Settings) at its right end. */
@Composable
private fun TitleRow(title: String) {
    Row(Modifier.fillMaxWidth().padding(start = LyrenneTokens.gutter, end = 4.dp, top = 20.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.displayMedium, modifier = Modifier.weight(1f))
        com.lyrenne.android.ui.LocalHeaderActions.current()
    }
}

/** One quiet row over a song list: how many, then shuffle and play together on the right. */
@Composable
private fun CompactActions(p: CollectionPage, source: String) {
    Row(Modifier.fillMaxWidth().padding(start = LyrenneTokens.gutter, end = 12.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("${p.songs.size}${if (p.loadingMore) "+" else ""} songs", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        com.lyrenne.android.ui.components.CollectionDownloadButton(p.songs, p.title, stillLoading = p.loadingMore)
        IconButton(onClick = { if (p.songs.isNotEmpty()) PlaySource.shuffle(p.songs, p.title, source) }) {
            Icon(Icons.Rounded.Shuffle, "Shuffle", tint = MaterialTheme.colorScheme.onSurface)
        }
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary)
                .clickable { if (p.songs.isNotEmpty()) PlaySource.play(p.songs, 0, p.title, source) },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.PlayArrow, "Play", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(26.dp)) }
    }
}

/** Saved albums or followed artists as a grid of covers. */
@Composable
private fun LibraryGrid(browseId: String, onOpen: (Item.Collection) -> Unit) {
    var list by remember(browseId) { mutableStateOf(Catalog.cached<List<Item.Collection>>("library:$browseId")) }
    var error by remember(browseId) { mutableStateOf<String?>(null) }
    LaunchedEffect(browseId) {
        Catalog.library(browseId).onSuccess { all -> all.filterIsInstance<Item.Collection>().let { list = it; Catalog.keep("library:$browseId", it) } }
            .onFailure { if (list == null) error = it.message }
    }
    val l = list
    when {
        error != null -> Message("This did not load. $error")
        l == null -> Column(Modifier.padding(LyrenneTokens.gutter)) { Skeleton(Modifier.fillMaxWidth().height(LyrenneTokens.tileWidth)) }
        l.isEmpty() -> Message("Nothing here yet")
        else -> androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
            columns = androidx.compose.foundation.lazy.grid.GridCells.Adaptive(LyrenneTokens.tileWidth),
            contentPadding = PaddingValues(start = LyrenneTokens.gutter, end = LyrenneTokens.gutter, top = 8.dp, bottom = BottomClearance),
            horizontalArrangement = Arrangement.spacedBy(LyrenneTokens.shelfGap),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(l.size) { i ->
                val c = l[i]
                MediaTile(c.title, c.subtitle, c.artUrl, round = c.kind == Item.Kind.Artist, onClick = { onOpen(c) }, width = Dp.Unspecified)
            }
        }
    }
}
