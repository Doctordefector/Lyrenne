package com.lyrenne.desktop.ui.screens

import com.lyrenne.desktop.download.DownloadStatus
import com.lyrenne.desktop.ui.components.label
import com.lyrenne.desktop.ui.components.removal
import com.lyrenne.desktop.ui.components.LyButton
import com.lyrenne.desktop.ui.components.LyOutlinedButton
import com.lyrenne.desktop.ui.components.SkeletonRows
import androidx.compose.foundation.lazy.rememberLazyListState
import com.lyrenne.desktop.ui.theme.LyrenneTokens
import com.lyrenne.desktop.ui.components.DetailTopBar
import com.lyrenne.desktop.ui.components.headerScrolledAway
import com.lyrenne.desktop.ui.components.DetailHeader
import com.lyrenne.desktop.ui.components.PlaySource
import com.lyrenne.desktop.ui.components.playingFrom
import com.lyrenne.desktop.ui.components.TrackRow
import com.lyrenne.desktop.ui.components.select
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.pages.PlaylistPage
import com.lyrenne.desktop.db.DatabaseHelper
import com.lyrenne.desktop.db.DownloadedIds
import com.lyrenne.desktop.sync.YouTubeWrites
import com.lyrenne.desktop.download.CarExport
import com.lyrenne.desktop.download.DownloadManager
import com.lyrenne.desktop.playback.DesktopPlayer
import com.lyrenne.desktop.sync.PlaylistCovers
import com.lyrenne.desktop.ui.components.CarExportStatus
import com.lyrenne.desktop.ui.components.CollapsibleSearchField
import com.lyrenne.desktop.ui.components.PlaylistSortMenu
import com.lyrenne.desktop.ui.components.rememberPlaylistSortState
import com.lyrenne.desktop.ui.components.matchesQuery
import com.lyrenne.desktop.ui.components.chooseExportFolder
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import timber.log.Timber
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The first page and where its next page comes from. True when the rest must be paged signed out:
 * the owner's view of a playlist with voting on (issue #20) holds 100 songs and no next-page token,
 * while the signed-out view of the same playlist pages normally.
 */
suspend fun loadPlaylistFirstPage(playlistId: String): Result<Pair<PlaylistPage, Boolean>> =
    YouTube.playlist(playlistId).map { page ->
        if (page.songsContinuation != null || page.songs.size < 100) return@map page to false
        val token = YouTube.playlist(playlistId, anonymous = true).getOrNull()?.songsContinuation
        Timber.i("Playlist $playlistId: no next page signed in, signed out ${if (token != null) "has one" else "has none either"}")
        if (token == null) page to false else page.copy(songsContinuation = token) to true
    }

private data class CachedPlaylist(
    val page: PlaylistPage,
    val songs: List<SongItem>,
    val continuation: String?,
    val signedOut: Boolean,
)

/** What has been loaded of each playlist this run, so reopening one shows all of it at once. */
private val playlistCache = java.util.concurrent.ConcurrentHashMap<String, CachedPlaylist>()

@Composable
fun PlaylistScreen(
    playlistId: String,
    player: DesktopPlayer,
    onBack: () -> Unit,
    onArtistClick: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    // rememberSaveable: App keeps this screen's state while it is under another on the back
    // stack, so going back restores the page and scroll position instead of refetching.
    val cached = remember(playlistId) { playlistCache[playlistId] }
    var playlistPage by rememberSaveable { mutableStateOf(cached?.page) }
    val savedPlaylist by remember(playlistId) {
        com.lyrenne.desktop.db.DatabaseHelper.getPlaylistById(playlistId.removePrefix("VL"))
    }.collectAsState(initial = null)
    var confirmDelete by remember { mutableStateOf(false) }
    val coverEditor = com.lyrenne.desktop.ui.components.rememberPlaylistCoverEditor()
    if (confirmDelete) savedPlaylist?.let {
        com.lyrenne.desktop.ui.components.DeletePlaylistDialog(it, onConfirmed = onBack, onDismiss = { confirmDelete = false })
    }
    var allSongs by rememberSaveable { mutableStateOf(cached?.songs.orEmpty()) }
    var isLoading by rememberSaveable { mutableStateOf(cached == null) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var continuation by rememberSaveable { mutableStateOf(cached?.continuation) }
    var pageSignedOut by rememberSaveable { mutableStateOf(cached?.signedOut ?: false) }
    var pageFailed by remember { mutableStateOf(false) }
    val playingId by player.select { it.currentSong?.id }
    var query by remember { mutableStateOf("") }
    val sortState = rememberPlaylistSortState()
    val downloadedIds by DownloadManager.downloadedIds.collectAsState()
    val downloads by DownloadManager.activeDownloads.collectAsState()
    var onlyMissing by remember { mutableStateOf(false) }
    var confirmRemoveDownloads by remember { mutableStateOf(false) }
    val missing = remember(allSongs, downloadedIds) { allSongs.map { it.id }.distinct().count { it !in downloadedIds } }
    val anyDownloaded = remember(allSongs, downloadedIds) { allSongs.any { it.id in downloadedIds } }
    // Remembered for the library list, once every page is in
    LaunchedEffect(allSongs, continuation) {
        if (continuation == null && allSongs.isNotEmpty()) withContext(Dispatchers.IO) {
            com.lyrenne.desktop.download.PlaylistSongIds.save(playlistId, allSongs.map { it.id })
        }
    }
    if (confirmRemoveDownloads) {
        val ids = allSongs.map { it.id }.distinct().filter { it in downloadedIds }
        com.lyrenne.desktop.ui.components.ConfirmDialog(
            title = "Remove these downloads?",
            text = "${ids.size} downloaded songs are deleted from this PC, including any that other playlists share. The playlist itself stays.",
            confirmLabel = "Remove",
            onConfirm = { DownloadManager.deleteDownloads(ids) },
            onDismiss = { confirmRemoveDownloads = false }
        )
    }
    // One page fetch at a time: scrolling, searching and Download All each page through the
    // playlist, and two of them reading the same continuation appended that page twice
    val pageLock = remember { Mutex() }

    LaunchedEffect(playlistId) {
        if (playlistPage != null) {
            // Already on screen. If it came from the cache, check YouTube for changes quietly.
            if (cached != null) loadPlaylistFirstPage(playlistId).onSuccess { (page, signedOut) ->
                pageLock.withLock {
                    val ids = page.songs.map { it.id }
                    val changed = ids != allSongs.take(ids.size).map { it.id } ||
                        page.playlist.songCountText != playlistPage?.playlist?.songCountText ||
                        (page.songsContinuation == null && ids.size != allSongs.size)
                    if (changed) {
                        playlistPage = page
                        allSongs = page.songs
                        continuation = page.songsContinuation
                        pageSignedOut = signedOut
                    }
                }
            }
            return@LaunchedEffect
        }
        isLoading = true
        error = null
        loadPlaylistFirstPage(playlistId).onSuccess { (page, signedOut) ->
            playlistPage = page
            allSongs = page.songs
            continuation = page.songsContinuation
            pageSignedOut = signedOut
        }.onFailure {
            error = friendlyErrorMessage(it, "Failed to load playlist")
        }
        isLoading = false
    }

    /**
     * Appends the next page. False once there is none, or when it fails to load. A failed page is
     * retried twice before giving up, and then the list ends in a Retry button (issue #20): a single
     * network blip used to end the playlist at 100 songs with nothing to say so.
     */
    suspend fun loadNextPage(): Boolean = pageLock.withLock {
        repeat(3) { attempt ->
            val cont = continuation ?: return false
            val result = YouTube.playlistContinuation(cont, anonymous = pageSignedOut)
            result.onSuccess { page ->
                allSongs = allSongs + page.songs
                continuation = page.continuation
                pageFailed = false
                Timber.i("Playlist $playlistId: +${page.songs.size} songs (${allSongs.size} loaded, more=${page.continuation != null})")
                return true
            }
            Timber.w("Playlist $playlistId: page after ${allSongs.size} songs failed (try ${attempt + 1}/3): ${result.exceptionOrNull()}")
            delay(1000L * (attempt + 1))
        }
        pageFailed = true
        false
    }

    suspend fun loadAllPages() {
        while (loadNextPage()) Unit
    }

    LaunchedEffect(playlistPage, allSongs, continuation) {
        playlistPage?.let { playlistCache[playlistId] = CachedPlaylist(it, allSongs, continuation, pageSignedOut) }
    }

    // "All downloaded" needs every page. When the first is all on disk, fetch the rest now
    // instead of waiting for a scroll to the end.
    LaunchedEffect(playlistPage) {
        if (playlistPage != null && continuation != null &&
            allSongs.all { it.id in DownloadedIds.flow.value }
        ) loadAllPages()
    }

    val listState = rememberLazyListState()

    var onlyDuplicates by rememberSaveable { mutableStateOf(false) }

    // Removing a song is for a playlist of your own, while signed in
    val auth by com.lyrenne.desktop.auth.AuthManager.authState.collectAsState()
    val canRemove = auth.isLoggedIn &&
        savedPlaylist?.removal() == com.lyrenne.desktop.sync.PlaylistRemoval.DELETE_OWN
    var songToRemove by remember { mutableStateOf<SongItem?>(null) }
    songToRemove?.let { song ->
        com.lyrenne.desktop.ui.components.ConfirmDialog(
            title = "Remove from playlist?",
            text = "\"${song.title}\" is removed from this playlist in Lyrenne and on YouTube Music.",
            confirmLabel = "Remove",
            onConfirm = {
                val id = playlistId.removePrefix("VL")
                // One copy only, as YouTube does
                val index = allSongs.indexOfFirst { it.id == song.id }
                if (index >= 0) allSongs = allSongs.filterIndexed { i, _ -> i != index }
                val gone = allSongs.none { it.id == song.id }
                scope.launch(Dispatchers.IO) {
                    if (gone) DatabaseHelper.removeSongFromPlaylist(id, song.id)
                    YouTubeWrites.removeFromPlaylist(id, song.id)
                }
                songToRemove = null
            },
            onDismiss = { songToRemove = null }
        )
    }

    // Load more while the end of the list is in view (issue #20). Watching the scroll position,
    // not one row's composition: a trigger on row size-5 fired once, and never again if that
    // page failed or the row was skipped. Keeps going while the list is too short to scroll.
    LaunchedEffect(playlistPage) {
        if (playlistPage == null) return@LaunchedEffect
        snapshotFlow {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            // The loaded count, so a page that leaves the end still in view asks again
            if (continuation != null && !pageFailed && last >= listState.layoutInfo.totalItemsCount - 8) allSongs.size else -1
        }.collect { loaded ->
            if (loaded >= 0 && !isLoadingMore) {
                isLoadingMore = true
                try { loadNextPage() } finally { isLoadingMore = false }
            }
        }
    }

    // A search or a sort has to see the whole playlist, not just the pages scrolled to so far
    // So does knowing what is missing: with pages unloaded the button cannot say "Downloaded"
    val needsAllPages = query.isNotBlank() || !sortState.isDefault || anyDownloaded || onlyDuplicates
    LaunchedEffect(needsAllPages, playlistPage) {
        if (needsAllPages && playlistPage != null) {
            isLoadingMore = true
            try {
                loadAllPages()
            } finally {
                isLoadingMore = false // also when clearing the search cancels this
            }
        }
    }

    // Play All and a click play the songs in the order shown (issue #16)
    val orderedSongs = remember(allSongs, sortState.sort, sortState.reversed, sortState.seed) {
        sortState.apply(allSongs, { it.title }, { song -> song.artists.joinToString { it.name } }, { it.album?.name })
    }
    val orderedInfos = remember(orderedSongs) { orderedSongs.map { it.toDesktopSongInfo() } }
    val duplicates = remember(orderedInfos) { com.lyrenne.desktop.ui.components.duplicatePositions(orderedInfos) }
    val shownSongs = remember(orderedSongs, query, onlyMissing, missing, downloadedIds, onlyDuplicates) {
        val matching = orderedSongs.withIndex().filter { (index, song) ->
            (!onlyDuplicates || index in duplicates) && (!onlyMissing || missing == 0 || song.id !in downloadedIds) && matchesQuery(query, song.title, song.album?.name, song.artists.joinToString { it.name })
        }
        // Copies side by side
        if (onlyDuplicates) matching.sortedBy { com.lyrenne.desktop.ui.components.duplicateKey(orderedInfos[it.index]) } else matching
    }

    val collapsed by remember { derivedStateOf { listState.headerScrolledAway() } }
    val source = PlaySource.playlist(playlistId)
    val playing = player.playingFrom(source)
    val playAll = {
        if (playing != null) player.togglePlayPause()
        else scope.launch { player.playQueue(orderedInfos, 0, source) }
        Unit
    }

    Column(modifier = Modifier.fillMaxSize()) {
        DetailTopBar(onBack, playlistPage?.playlist?.title.orEmpty(), collapsed, onPlay = if (playlistPage != null) playAll else null, playing = playing)

        when {
            isLoading -> {
                Box(Modifier.fillMaxSize().padding(horizontal = LyrenneTokens.contentPadding)) { SkeletonRows() }
            }
            error != null -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(error ?: "", color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(16.dp))
                        LyButton(onClick = {
                            scope.launch {
                                isLoading = true
                                error = null
                                loadPlaylistFirstPage(playlistId).onSuccess { (page, signedOut) ->
                                    playlistPage = page
                                    allSongs = page.songs
                                    continuation = page.songsContinuation
                                    pageSignedOut = signedOut
                                }.onFailure { error = friendlyErrorMessage(it, "Failed to load playlist") }
                                isLoading = false
                            }
                        }) { Text("Retry") }
                    }
                }
            }
            playlistPage != null -> {
                val page = playlistPage!!

                com.lyrenne.desktop.ui.components.ScrollbarLazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(horizontal = LyrenneTokens.contentPadding)
                ) {
                    item {
                        DetailHeader(
                            // This page was read before a cover changed here; the saved row has the new one
                            thumbnail = savedPlaylist?.takeIf { PlaylistCovers.changedHere(it.id) }?.thumbnailUrl
                                ?: page.playlist.thumbnail,
                            kind = "Playlist",
                            title = page.playlist.title,
                            meta = listOfNotNull(
                                page.playlist.author?.name,
                                page.playlist.songCountText,
                                when {
                                    !anyDownloaded || continuation != null -> null
                                    missing == 0 -> "Downloaded"
                                    else -> "$missing not downloaded"
                                }
                            ).joinToString(" • "),
                            onPlay = playAll,
                            playing = playing,
                            onShuffle = { scope.launch { player.playQueue(allSongs.map { it.toDesktopSongInfo() }.shuffled(), 0, source) } },
                            onDownload = {
                                // Load ALL remaining pages before downloading
                                DownloadManager.queueWhenLoaded(page.playlist.title) {
                                    loadAllPages()
                                    if (continuation == null) {
                                        com.lyrenne.desktop.download.PlaylistSongIds.save(playlistId, allSongs.map { it.id })
                                    }
                                    allSongs.map { it.toDesktopSongInfo() }
                                }
                            },
                            downloadIds = allSongs.map { it.id },
                            downloadComplete = continuation == null,
                            below = {
                                CarExportStatus()
                                com.lyrenne.desktop.ui.components.PlaylistCoverStatus(playlistId.removePrefix("VL"))
                            },
                            more = { close ->
                                DropdownMenuItem(
                                    text = { Text("Smart shuffle") },
                                    leadingIcon = { Icon(Icons.Default.AutoAwesome, null) },
                                    onClick = {
                                        close()
                                        scope.launch { player.smartShuffle(allSongs.map { it.toDesktopSongInfo() }, source) }
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Find duplicates") },
                                    leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                                    onClick = { close(); query = ""; onlyDuplicates = true }
                                )
                                DropdownMenuItem(
                                    text = { Text("Export to folder") },
                                    leadingIcon = { Icon(Icons.Default.DirectionsCar, null) },
                                    onClick = {
                                        close()
                                        val targetDir = chooseExportFolder(page.playlist.title)
                                        if (targetDir != null) scope.launch {
                                            loadAllPages()
                                            CarExport.exportSongs(allSongs.map { it.toDesktopSongInfo() }, targetDir)
                                        }
                                    }
                                )
                                if (anyDownloaded) {
                                    DropdownMenuItem(
                                        text = { Text("Remove downloads") },
                                        leadingIcon = { Icon(Icons.Default.DeleteSweep, null) },
                                        onClick = { close(); confirmRemoveDownloads = true }
                                    )
                                }
                                // Only for a playlist that is in the library
                                savedPlaylist?.removal()?.let { removal ->
                                    HorizontalDivider()
                                    savedPlaylist?.let { com.lyrenne.desktop.ui.components.PlaylistCoverMenuItems(it, coverEditor, close) }
                                    DropdownMenuItem(
                                        text = { Text(removal.label, color = MaterialTheme.colorScheme.error) },
                                        leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                        onClick = { close(); confirmDelete = true }
                                    )
                                }
                            }
                        )
                    }

                    // Search and sort share one row at the head of the list.
                    item {
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.End
                        ) {
                            if (onlyDuplicates) {
                                FilterChip(
                                    selected = true,
                                    onClick = { onlyDuplicates = false },
                                    label = { Text(if (duplicates.isEmpty()) "No duplicates found" else "Duplicates (${duplicates.size})") },
                                    trailingIcon = { Icon(Icons.Default.Close, "Show all songs") }
                                )
                                Spacer(Modifier.weight(1f))
                            }
                            if (anyDownloaded && missing > 0) {
                                FilterChip(
                                    selected = onlyMissing,
                                    onClick = { onlyMissing = !onlyMissing },
                                    label = { Text("Not downloaded ($missing)") }
                                )
                                Spacer(Modifier.weight(1f))
                            }
                            CollapsibleSearchField(query, { query = it }, placeholder = "Search this playlist")
                            PlaylistSortMenu(sortState)
                        }
                    }

                    if (shownSongs.isEmpty() && query.isNotBlank() && !isLoadingMore) {
                        item {
                            Text(
                                "No songs in this playlist match \"${query.trim()}\"",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }

                    // Song list. A click plays the whole playlist from that song, filtered or not.
                    items(shownSongs) { (index, song) ->
                        TrackRow(
                            song = orderedInfos[index],
                            player = player,
                            explicit = song.explicit,
                            // A failed download says why in place of the artist
                            subtitle = downloads[song.id]?.error
                                ?.takeIf { downloads[song.id]?.status == DownloadStatus.ERROR }
                                ?.let { "Download failed: $it" }
                                ?: com.lyrenne.desktop.ui.components.duplicateSubtitle(orderedInfos[index], index in duplicates),
                            isPlaying = playingId == song.id,
                            onClick = { scope.launch { player.playQueue(orderedInfos, index, source) } }
                        ) { close ->
                            if (canRemove) {
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text("Remove from playlist", color = MaterialTheme.colorScheme.error) },
                                    leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                    onClick = { close(); songToRemove = song }
                                )
                            }
                        }
                    }

                    // Loading more indicator
                    if (isLoadingMore) {
                        item {
                            Box(
                                Modifier.fillMaxWidth().padding(16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp))
                            }
                        }
                    }

                    if (pageFailed && !isLoadingMore) {
                        item {
                            Row(
                                Modifier.fillMaxWidth().padding(16.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "Couldn't load the rest of this playlist",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                TextButton(onClick = { pageFailed = false }) { Text("Retry") }
                            }
                        }
                    }

                    item { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
    }
}
