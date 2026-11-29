package com.lyrenne.android

import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.lyrenne.android.screens.SecondScreenPresentation
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lyrenne.android.auth.SignInActivity
import com.lyrenne.android.hardware.DeviceProfile
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.playback.Track
import com.lyrenne.android.screens.SecondScreenActivity
import com.lyrenne.android.ui.DeckPlayer
import com.lyrenne.android.ui.LyricsView
import com.lyrenne.android.ui.NowPlayingCard
import com.lyrenne.android.ui.Transport
import com.lyrenne.android.ui.theme.LyrenneTheme
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.SongItem
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        PlayerHub.connect(applicationContext)
        setContent {
            LyrenneTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Home(
                        onSignIn = { startActivity(Intent(this, SignInActivity::class.java)) },
                        onSecondScreen = { id ->
                            // Presentation first: it never takes the gamepad from a game on the
                            // other screen. A full Activity only when the display refuses it.
                            val host = if (Build.VERSION.SDK_INT >= 31) applicationContext else this
                            when {
                                SecondScreenPresentation.isShowing -> SecondScreenPresentation.hide()
                                !SecondScreenPresentation.show(host, id) -> SecondScreenActivity.open(this, id)
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun Home(onSignIn: () -> Unit, onSecondScreen: (Int) -> Unit) {
    val device by DeviceProfile.current.collectAsState()
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        // Wide screens (landscape handhelds, tablets, an unfolded foldable) get search and the
        // deck side by side; a phone in portrait stacks them with a compact player under search.
        if (maxWidth > 720.dp) {
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    TopRow(device.extraDisplays.firstOrNull()?.id, onSignIn, onSecondScreen)
                    SearchPane(Modifier.weight(1f))
                }
                DeckPlayer(
                    Modifier.weight(1f).fillMaxHeight()
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                )
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                TopRow(device.extraDisplays.firstOrNull()?.id, onSignIn, onSecondScreen)
                SearchPane(Modifier.weight(1f))
                CompactPlayer()
            }
        }
    }
}

@Composable
private fun TopRow(extraDisplay: Int?, onSignIn: () -> Unit, onSecondScreen: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Lyrenne", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.weight(1f))
        if (extraDisplay != null) {
            AssistChip(
                onClick = { onSecondScreen(extraDisplay) },
                label = { Text("Lyrics on other screen") },
                leadingIcon = { Icon(Icons.Rounded.Tv, null, Modifier.size(18.dp)) },
            )
        }
        IconButton(onClick = onSignIn) { Icon(Icons.Rounded.AccountCircle, "Sign in") }
    }
}

@Composable
private fun SearchPane(modifier: Modifier) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Track>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun search() {
        if (query.isBlank()) return
        status = "Searching..."
        scope.launch {
            YouTube.search(query, YouTube.SearchFilter.FILTER_SONG)
                .onSuccess { r ->
                    results = r.items.filterIsInstance<SongItem>().map { it.toTrack() }
                    status = if (results.isEmpty()) "Nothing found" else null
                }
                .onFailure { status = "Search failed: ${it.message}" }
        }
    }
    Column(modifier.padding(horizontal = 16.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Songs, artists, lyrics you half remember") },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { search() }),
            modifier = Modifier.fillMaxWidth(),
        )
        status?.let { Text(it, Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        LazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(results) { i, t ->
                Row(
                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)
                        .clickable { PlayerHub.playQueue(results, i) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AsyncImage(
                        t.artUrl, null, contentScale = ContentScale.Crop,
                        modifier = Modifier.size(48.dp).clip(MaterialTheme.shapes.medium),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        Text(t.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactPlayer() {
    val now by PlayerHub.state.collectAsState()
    if (now.track == null) return
    Column(
        Modifier.fillMaxWidth().padding(8.dp).clip(MaterialTheme.shapes.extraLarge)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(12.dp)
    ) {
        NowPlayingCard(now, artSize = 48.dp)
        Box(Modifier.fillMaxWidth().height(160.dp)) { LyricsView(now, Modifier.fillMaxSize(), textSize = 18.sp) }
        Transport(now, Modifier.fillMaxWidth())
    }
}

private fun SongItem.toTrack() = Track(
    id = id,
    title = title,
    // Search results carry the "," and "&" between artists as artist entries of their own
    artist = artists.map { it.name.trim() }.filter { n -> n.any { it.isLetterOrDigit() } }.joinToString(", "),
    artUrl = thumbnail,
    durationMs = (duration ?: 0) * 1000L,
)
