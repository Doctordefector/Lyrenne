package com.lyrenne.android.screens.deck

import android.os.SystemClock
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lyrenne.android.lyrics.LyricsRepository
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.settings.Prefs

/** The smallest touch target on the deck. Thumbs reach a handheld's bottom screen at an angle, without looking. */
internal val MinTouch = 56.dp

/** The deck's modes, in swipe order. */
internal enum class DeckPage(val label: String) { NOW("Now playing"), LYRICS("Lyrics"), PAD("Controls"), QUEUE("Queue"), MUSIC("Pick music"), VISUALIZER("Visualizer") }

/** Whatever belongs on an extra display of this [role]. */
@Composable
fun SecondScreenContent(role: ScreenRole, modifier: Modifier = Modifier) = when (role) {
    ScreenRole.DECK -> DeckScreen(modifier)
    ScreenRole.STAGE -> StageScreen(modifier)
}

/**
 * The bottom-screen deck, for a 3.9 to 5 inch, near-square touch screen held below a game: a slim
 * now-playing header over a pager of modes. First comes Now (cover and controls beside live
 * karaoke lyrics), then full lyrics, a big control pad, the queue, a music picker and a
 * visualizer. With nothing playing it is the music picker alone. Everything sits
 * on the cover-tinted backdrop from design/LYRENNE_LOOK.md, like the phone player.
 */
@Composable
fun DeckScreen(modifier: Modifier = Modifier) {
    val now by PlayerHub.state.collectAsState()
    KeepScreenOnWhilePlaying(now.isPlaying)
    // Asked for here rather than on the lyrics page, so they are ready when it is swiped to
    LaunchedEffect(now.track?.id) { LyricsRepository.request(now.track) }
    val pages = DeckPage.entries
    val pager = rememberPagerState(initialPage = Prefs.deckPage.value.coerceIn(0, pages.lastIndex)) { pages.size }
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect { Prefs.deckPage.set(it) } }
    val hues = com.lyrenne.android.ui.theme.rememberArtHues(now.track?.artUrl)
    Box(modifier) {
    com.lyrenne.android.ui.components.ArtBackdrop(hues, now.isPlaying, Modifier.fillMaxSize())
    // Nothing to control yet: the deck is a music picker until something plays
    if (now.track == null && now.queue.isEmpty()) {
        DeckPick(Modifier.fillMaxSize(), standalone = true)
        return@Box
    }
    Column(Modifier.fillMaxSize()) {
        // Now already shows the song large; the header is for the other pages
        if (pages[pager.currentPage] != DeckPage.NOW) DeckHeader(now)
        HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { page ->
            val pageModifier = Modifier.fillMaxSize()
            when (pages[page]) {
                DeckPage.NOW -> DeckNow(now, pageModifier)
                DeckPage.LYRICS -> com.lyrenne.android.ui.player.LyricsList(now, com.lyrenne.android.ui.theme.LyrenneText.lyricsPhone, pageModifier, sidePadding = 24.dp)
                DeckPage.PAD -> DeckPad(now, pageModifier)
                DeckPage.QUEUE -> DeckQueue(now, pageModifier)
                DeckPage.MUSIC -> DeckPick(pageModifier)
                DeckPage.VISUALIZER -> Visualizer(now.isPlaying, pageModifier.padding(16.dp))
            }
        }
        PageDots(pages.size, pager.currentPage, pages[pager.currentPage].label)
    }
    }
}

/** Cover, title and artist (or why it is not playing), with a thin progress line along the bottom. */
@Composable
private fun DeckHeader(now: NowPlaying) {
    val position = rememberLivePosition(now)
    val accent = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Row(
        Modifier.fillMaxWidth()
            .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.25f))
            .drawBehind {
                // Read here, in draw, so the line moves every frame without recomposing the header
                val h = 3.dp.toPx()
                val fraction = if (now.durationMs > 0) (position.value.toFloat() / now.durationMs).coerceIn(0f, 1f) else 0f
                drawRect(track, Offset(0f, size.height - h), Size(size.width, h))
                drawRect(accent, Offset(0f, size.height - h), Size(size.width * fraction, h))
            }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = now.track?.artUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(44.dp).clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                now.track?.title ?: "Nothing playing",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val error = now.error
            Text(
                error ?: now.track?.artist.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        DeckButtons()
    }
}

/** Where the pager is. Not a control: dots this small would break the 56 dp rule, so pages are swiped. */
@Composable
private fun PageDots(count: Int, current: Int, label: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics { contentDescription = "$label, page ${current + 1} of $count" },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(count) { i ->
            val width by animateDpAsState(if (i == current) 18.dp else 6.dp, label = "dot")
            Box(
                Modifier.padding(horizontal = 3.dp).width(width).height(6.dp).clip(CircleShape)
                    .background(
                        if (i == current) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                    )
            )
        }
    }
}

/** Keeps the panel awake only while music plays, so a deck left over a paused song lets it sleep. */
@Composable
internal fun KeepScreenOnWhilePlaying(playing: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, playing) {
        view.keepScreenOn = playing
        onDispose { view.keepScreenOn = false }
    }
}

/**
 * The playback position, moved on every frame between PlayerHub's 5 Hz reports so lyric lines and
 * the progress line do not step. Read it in draw or through derivedStateOf, never straight in
 * composition, or the reader recomposes every frame.
 */
@Composable
internal fun rememberLivePosition(now: NowPlaying): State<Long> {
    val position = remember { mutableLongStateOf(now.positionMs) }
    LaunchedEffect(now.positionMs, now.isPlaying, now.durationMs) {
        val base = now.positionMs
        val start = SystemClock.uptimeMillis()
        position.longValue = base
        if (!now.isPlaying) return@LaunchedEffect
        val end = now.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE
        while (true) {
            withFrameMillis { }
            // At most a second ahead of the last report, in case reports stop (a stalled stream)
            val ahead = (SystemClock.uptimeMillis() - start).coerceAtMost(1000)
            position.longValue = (base + ahead).coerceAtMost(end)
        }
    }
    return position
}
