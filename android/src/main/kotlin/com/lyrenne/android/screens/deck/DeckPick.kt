package com.lyrenne.android.screens.deck

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lyrenne.android.download.Downloads
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.playback.Track
import com.lyrenne.android.ui.Catalog
import com.lyrenne.android.ui.Item
import com.lyrenne.android.ui.PlaySource
import com.lyrenne.android.ui.Shelf
import com.lyrenne.android.ui.components.Art
import com.metrolist.innertube.YouTube
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Picking music on the deck, without the main screen: a game can keep the top screen and the
 * bottom one still starts a song. Before this, opening the deck with nothing playing left a
 * "Nothing playing" page and no way to change that from down there.
 *
 * Taps only. The deck never takes key focus (or it would take the gamepad from the game), so it
 * cannot type: search sends the listener to the full app on the main screen. A playlist or album
 * starts with its first page and the rest joins the queue once it has loaded.
 *
 * @param standalone shown by itself because nothing is playing: carries its own title and the
 *   deck's Close and Back-to-main buttons, which the pager's header would otherwise hold
 */
@Composable
internal fun DeckPick(modifier: Modifier = Modifier, standalone: Boolean = false) {
    val signedIn = YouTube.cookie != null
    val scope = rememberCoroutineScope()
    var quick by remember { mutableStateOf<List<Shelf>>(emptyList()) }
    var playlists by remember { mutableStateOf<List<Item.Collection>>(emptyList()) }
    var homeError by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf<String?>(null) }
    val downloads by Downloads.done.collectAsState()
    val actions = LocalDeckActions.current

    LaunchedEffect(Unit) {
        Catalog.home().onSuccess { h ->
            // The first shelf of songs (Quick picks, Listen again) and the first of albums or
            // playlists: enough to start something, short enough to scroll with a thumb
            val songs = h.shelves.firstOrNull { s -> s.items.count { it is Item.Song } >= 4 }
            val lists = h.shelves.firstOrNull { s -> s !== songs && s.items.any { it is Item.Collection && it.kind != Item.Kind.Artist } }
            quick = listOfNotNull(songs, lists)
        }.onFailure { homeError = it.message }
    }
    LaunchedEffect(signedIn) {
        if (signedIn) Catalog.libraryPlaylists().onSuccess { list -> playlists = list.filterIsInstance<Item.Collection>() }
    }

    fun start(c: Item.Collection, shuffle: Boolean) {
        if (loading != null) return
        loading = c.id
        scope.playCollection(c, shuffle) { loading = null }
    }

    LazyColumn(modifier, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
        if (standalone) item {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Nothing playing", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    Text("Pick something here, the game keeps the top screen", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DeckButtons()
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (signedIn) BigChoice(Icons.Rounded.Shuffle, "Shuffle likes", busy = loading == Catalog.likedMusic.id, Modifier.weight(1f)) {
                    start(Catalog.likedMusic, shuffle = true)
                }
                if (downloads.isNotEmpty()) BigChoice(Icons.Rounded.DownloadDone, "Downloads", busy = false, Modifier.weight(1f)) {
                    PlaySource.shuffle(downloads.values.map { it.track.toTrack() }, "Downloads")
                }
                if (actions != null) BigChoice(Icons.Rounded.Search, "Search", busy = false, Modifier.weight(1f), onClick = actions.backToMain)
            }
        }
        quick.forEach { shelf ->
            item { Heading(shelf.title) }
            val shown = shelf.items.filter { it is Item.Song || (it is Item.Collection && it.kind != Item.Kind.Artist) }.take(8)
            items(shown) { item ->
                when (item) {
                    is Item.Song -> PickRow(item.title, item.subtitle, item.artUrl, busy = false) {
                        val queue = shown.filterIsInstance<Item.Song>().map { it.track }
                        PlaySource.play(queue, queue.indexOfFirst { it.id == item.track.id }.coerceAtLeast(0), shelf.title)
                    }
                    is Item.Collection -> PickRow(item.title, item.subtitle, item.artUrl, busy = loading == item.id) { start(item, shuffle = false) }
                }
            }
        }
        if (playlists.isNotEmpty()) {
            item { Heading("Your playlists") }
            items(playlists.take(30)) { p -> PickRow(p.title, p.subtitle, p.artUrl, busy = loading == p.id) { start(p, shuffle = false) } }
        }
        if (quick.isEmpty() && playlists.isEmpty()) item {
            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    if (homeError != null) "Could not load music. Downloads still play offline." else "Loading music...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Starts [c] as soon as its first page is in, then queues the rest once paging finishes, if the
 * listener has not started something else meanwhile. A Liked Music of thousands would otherwise
 * keep the deck waiting for every page before a note played.
 */
private fun CoroutineScope.playCollection(c: Item.Collection, shuffle: Boolean, done: () -> Unit) = launch {
    var started: List<Track>? = null
    fun begin(songs: List<Track>) {
        started = songs
        if (shuffle) PlaySource.shuffle(songs, c.title) else PlaySource.play(songs, 0, c.title)
    }
    val page = Catalog.collection(c) { p -> if (started == null && p.songs.isNotEmpty()) { begin(p.songs); done() } }
    page.onSuccess { p ->
        val first = started
        if (first == null) { if (p.songs.isNotEmpty()) begin(p.songs); return@onSuccess }
        val rest = p.songs.drop(first.size)
        val stillOurs = PlaySource.label.value == c.title && PlayerHub.state.value.queue.size == first.size
        if (rest.isNotEmpty() && stillOurs) PlayerHub.addToQueue(if (shuffle) rest.shuffled() else rest)
    }
    done()
}

@Composable
private fun Heading(text: String) {
    Text(
        text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(start = 8.dp, top = 14.dp, bottom = 6.dp),
    )
}

@Composable
private fun BigChoice(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, busy: Boolean, modifier: Modifier, onClick: () -> Unit) {
    FilledTonalButton(onClick, modifier.height(MinTouch), contentPadding = PaddingValues(horizontal = 10.dp)) {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Icon(icon, null, Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PickRow(title: String, subtitle: String?, artUrl: String?, busy: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(MaterialTheme.shapes.large).clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Art(artUrl, Modifier.size(48.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (busy) {
            Spacer(Modifier.width(8.dp))
            CircularProgressIndicator(Modifier.size(22.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh), strokeWidth = 2.dp)
        }
    }
}
