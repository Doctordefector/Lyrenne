package com.lyrenne.android.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AvTimer
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.ui.PlaySource
import com.lyrenne.android.ui.components.Art
import com.lyrenne.android.ui.components.ArtBackdrop
import com.lyrenne.android.ui.components.formatTime
import com.lyrenne.android.ui.components.reducedMotion
import com.lyrenne.android.ui.components.rememberSmoothPosition
import com.lyrenne.android.ui.theme.LyrenneText
import com.lyrenne.android.ui.theme.LyrenneTokens
import com.lyrenne.android.ui.theme.TintSurface
import com.lyrenne.android.ui.theme.animatedTint
import com.lyrenne.android.ui.theme.rememberArtHues

private val Lit = Color(0xFFECE8E2)

/**
 * The floating dock above the bottom bar: art-tinted, art, title over artist, Play and Next, a
 * gold progress hairline along its bottom edge. Tap or swipe up opens the player; a sideways
 * swipe skips.
 */
@Composable
fun MiniPlayer(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val now by PlayerHub.state.collectAsState()
    val track = now.track ?: return
    val hues = rememberArtHues(track.artUrl)
    val bg = animatedTint(hues, TintSurface.Dock)
    val gold = MaterialTheme.colorScheme.primary
    val progress = if (now.durationMs > 0) now.positionMs.toFloat() / now.durationMs else 0f
    Row(
        modifier.fillMaxWidth().height(LyrenneTokens.dockHeight)
            .shadow(12.dp, RoundedCornerShape(LyrenneTokens.radiusDock))
            .clip(RoundedCornerShape(LyrenneTokens.radiusDock))
            .background(bg)
            .drawBehind {
                drawLine(gold, Offset(0f, size.height - 1.dp.toPx()), Offset(size.width * progress, size.height - 1.dp.toPx()), 2.dp.toPx())
            }
            .clickable(onClick = onOpen)
            .pointerInput(Unit) {
                var dx = 0f
                detectHorizontalDragGestures(onDragEnd = {
                    if (dx < -120) PlayerHub.next() else if (dx > 120) PlayerHub.previous()
                    dx = 0f
                }) { _, d -> dx += d }
            }
            .padding(start = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Art(track.artUrl, Modifier.size(44.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(track.title, style = MaterialTheme.typography.titleMedium, color = Lit, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, style = MaterialTheme.typography.bodyMedium, color = Lit.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = { PlayerHub.togglePlay() }) {
            Icon(if (now.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (now.isPlaying) "Pause" else "Play", tint = Lit, modifier = Modifier.size(28.dp))
        }
        IconButton(onClick = { PlayerHub.next() }) {
            Icon(Icons.Rounded.SkipNext, "Next", tint = Lit, modifier = Modifier.size(28.dp))
        }
    }
}

/**
 * The player. Phone: one column over the moving art backdrop (cover, title, seek, transport, the
 * live lyrics card), lyrics expanding to full screen. [pane] = true is the permanent right pane of
 * the wide layout, without the close chevron.
 */
@Composable
fun NowPlayingScreen(onClose: () -> Unit, modifier: Modifier = Modifier, pane: Boolean = false) {
    val now by PlayerHub.state.collectAsState()
    val hues = rememberArtHues(now.track?.artUrl)
    var fullLyrics by rememberSaveable { mutableStateOf(false) }
    var queueOpen by rememberSaveable { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val songMenu = com.lyrenne.android.ui.components.LocalSongMenu.current
    if (!pane) BackHandler { if (queueOpen) queueOpen = false else if (fullLyrics) fullLyrics = false else onClose() }
    if (pane) BackHandler(enabled = queueOpen) { queueOpen = false }
    val openMenu = { menuOpen = true }
    Box(modifier.fillMaxSize()) {
        ArtBackdrop(hues, now.isPlaying, Modifier.fillMaxSize())
        if (menuOpen) PlayerMenuSheet(now.speed, onDismiss = { menuOpen = false }, onQueue = { queueOpen = true }, onSongMenu = { now.track?.let(songMenu) })
        if (queueOpen) {
            QueueScreen(now, onClose = { queueOpen = false })
            return@Box
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Wider than tall and not the tablet pane: the same side-by-side player as the deck,
            // so Lyrenne looks one way on every landscape screen, the Thor's two included
            if (!pane && maxWidth > maxHeight) {
                Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onClose) { Icon(Icons.Rounded.KeyboardArrowDown, "Close", tint = Lit, modifier = Modifier.size(32.dp)) }
                        val from by PlaySource.label
                        Text(if (from.isNotBlank()) "Playing from $from" else "", style = MaterialTheme.typography.labelLarge, color = Lit.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        IconButton(onClick = { queueOpen = true }) { Icon(Icons.Rounded.QueueMusic, "Queue", tint = Lit) }
                        IconButton(onClick = openMenu) { Icon(Icons.Rounded.MoreVert, "More", tint = Lit) }
                    }
                    SideBySidePlayer(now, Modifier.weight(1f).fillMaxWidth())
                }
            } else {
                AnimatedContent(fullLyrics, transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(200)) }, label = "lyrics") { full ->
                    if (full) FullLyrics(now, onCollapse = { fullLyrics = false }, wide = pane)
                    else PlayerColumn(now, pane, onClose, onExpandLyrics = { fullLyrics = true }, onMenu = openMenu, onQueue = { queueOpen = true })
                }
            }
        }
    }
}

@Composable
private fun PlayerColumn(now: NowPlaying, pane: Boolean, onClose: () -> Unit, onExpandLyrics: () -> Unit, onMenu: () -> Unit, onQueue: () -> Unit) {
    val hues = rememberArtHues(now.track?.artUrl)
    val cardColor = animatedTint(hues, TintSurface.LyricsCard)
    val still = reducedMotion()
    val artScale by animateFloatAsState(if (now.isPlaying || still) 1f else 0.94f, tween(400), label = "art")
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!pane) {
                IconButton(onClick = onClose) { Icon(Icons.Rounded.KeyboardArrowDown, "Close", tint = Lit, modifier = Modifier.size(32.dp)) }
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                val from by PlaySource.label
                if (from.isNotBlank()) {
                    Text("PLAYING FROM", style = MaterialTheme.typography.labelSmall, color = Lit.copy(alpha = 0.6f))
                    Text(from, style = MaterialTheme.typography.labelLarge, color = Lit, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            IconButton(onClick = onMenu) { Icon(Icons.Rounded.MoreVert, "More", tint = Lit) }
        }
        val sleep by PlayerHub.sleep.collectAsState()
        val sleepText = sleepLabel(sleep, System.currentTimeMillis())
        val fast = kotlin.math.abs(now.speed - 1f) > 0.01f
        if (sleepText != null || fast) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                // A changed speed sticks across songs, so it is always on show, and a tap opens the menu
                if (fast) Text(
                    speedLabel(now.speed), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.primary).clickable(onClick = onMenu).padding(horizontal = 10.dp, vertical = 4.dp),
                )
                if (sleepText != null) Text(sleepText, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
        Spacer(Modifier.height(16.dp))
        Art(
            now.track?.artUrl,
            Modifier.fillMaxWidth().aspectRatio(1f)
                .graphicsLayer { scaleX = artScale; scaleY = artScale }
                .shadow(24.dp, RoundedCornerShape(LyrenneTokens.radiusCard), ambientColor = Color.Black, spotColor = Color.Black),
            RoundedCornerShape(LyrenneTokens.radiusCard),
        )
        Spacer(Modifier.height(28.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(now.track?.title ?: "Nothing playing", style = LyrenneText.playerTitle, color = Lit, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(now.track?.artist.orEmpty(), style = MaterialTheme.typography.titleMedium, color = Lit.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            now.track?.let { LikeButton(it.id) }
        }
        Spacer(Modifier.height(18.dp))
        SeekBar(now)
        now.error?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        }
        Spacer(Modifier.height(10.dp))
        Transport(now, big = true)
        Spacer(Modifier.height(24.dp))
        lyricsWindow(now)?.let { (lines, current) ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(LyrenneTokens.radiusDock)).background(cardColor)
                    .clickable(onClick = onExpandLyrics).padding(20.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Lyrics", style = MaterialTheme.typography.labelLarge, color = Lit.copy(alpha = 0.8f), modifier = Modifier.weight(1f))
                    Icon(Icons.Rounded.OpenInFull, "Full screen lyrics", tint = Lit.copy(alpha = 0.8f), modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.height(10.dp))
                val lyricsState by com.lyrenne.android.lyrics.LyricsRepository.state.collectAsState()
                val romanize by com.lyrenne.android.settings.Prefs.lyricsRomanize.flow.collectAsState()
                lines.forEachIndexed { i, line ->
                    val color = when {
                        current == -1 -> Lit.copy(alpha = 0.85f) // plain lyrics, nothing being sung
                        i == current -> Lit
                        else -> Lit.copy(alpha = 0.5f)
                    }
                    Column(Modifier.padding(vertical = 3.dp)) {
                        Text(line.text.ifBlank { "♪" }, style = LyrenneText.lyricsCard, color = color)
                        if (romanize) Romanized(lyricsState.romanized[line.text], LyrenneText.lyricsCard, color)
                    }
                }
            }
        }
        UpNext(now, onQueue)
        Spacer(Modifier.height(32.dp))
    }
}

/** The next three songs, YouTube Music's split queue answered in a card under the lyrics. */
@Composable
private fun UpNext(now: NowPlaying, onQueue: () -> Unit) {
    val next = now.queue.drop(now.queueIndex + 1).take(3)
    if (next.isEmpty()) return
    Spacer(Modifier.height(16.dp))
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(LyrenneTokens.radiusDock))
            .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.6f)).padding(vertical = 14.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Up next", style = MaterialTheme.typography.labelLarge, color = Lit.copy(alpha = 0.8f), modifier = Modifier.weight(1f))
            Text(
                "Queue", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clip(CircleShape).clickable(onClick = onQueue).padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        next.forEachIndexed { i, t ->
            Row(
                Modifier.fillMaxWidth().clickable { PlayerHub.playAt(now.queueIndex + 1 + i) }.padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Art(t.artUrl, Modifier.size(40.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.title, style = MaterialTheme.typography.titleSmall, color = Lit, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(t.artist, style = MaterialTheme.typography.bodySmall, color = Lit.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun FullLyrics(now: NowPlaying, onCollapse: () -> Unit, wide: Boolean) {
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Art(now.track?.artUrl, Modifier.size(56.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(now.track?.title.orEmpty(), style = MaterialTheme.typography.titleMedium, color = Lit, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(now.track?.artist.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = Lit.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val lyrics by com.lyrenne.android.lyrics.LyricsRepository.state.collectAsState()
            var timing by remember { mutableStateOf(false) }
            if (lyrics.synced && !lyrics.lines.isNullOrEmpty()) {
                IconButton(onClick = { timing = !timing }) {
                    Icon(Icons.Rounded.AvTimer, "Lyrics timing", tint = if (lyrics.offsetMs != 0L || timing) MaterialTheme.colorScheme.primary else Lit.copy(alpha = 0.8f))
                }
            }
            IconButton(onClick = onCollapse) { Icon(Icons.Rounded.KeyboardArrowDown, "Back to player", tint = Lit, modifier = Modifier.size(32.dp)) }
            if (timing) TimingBar(lyrics.offsetMs, onDone = { timing = false })
        }
        LyricsList(now, if (wide) LyrenneText.lyricsWide else LyrenneText.lyricsPhone, Modifier.weight(1f).fillMaxWidth())
        Column(Modifier.padding(horizontal = 28.dp, vertical = 8.dp)) {
            SeekBar(now)
            Transport(now, big = false)
        }
    }
}

/**
 * Lyrics running ahead or behind the song: nudge them a quarter second at a time. Kept per song,
 * and said in words ("0.5 s earlier"), never as a signed number.
 */
@Composable
private fun TimingBar(offsetMs: Long, onDone: () -> Unit) {
    androidx.compose.ui.window.Popup(alignment = Alignment.TopCenter, offset = androidx.compose.ui.unit.IntOffset(0, 200), onDismissRequest = onDone) {
        Row(
            Modifier.clip(RoundedCornerShape(LyrenneTokens.radiusDock)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val step = com.lyrenne.android.lyrics.LyricsOffsets.STEP_MS
            TextButtonLike("Later") { com.lyrenne.android.lyrics.LyricsRepository.nudge(-step) }
            Column(Modifier.width(120.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(com.lyrenne.android.lyrics.LyricsOffsets.describe(offsetMs), style = MaterialTheme.typography.labelLarge, color = Lit)
                if (offsetMs != 0L) Text(
                    "Reset", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clip(CircleShape).clickable { com.lyrenne.android.lyrics.LyricsRepository.setOffset(0) }.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
            TextButtonLike("Earlier") { com.lyrenne.android.lyrics.LyricsRepository.nudge(step) }
        }
    }
}

@Composable
private fun TextButtonLike(label: String, onClick: () -> Unit) {
    Text(
        label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimary,
        modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.primary).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

@Composable
fun SeekBar(now: NowPlaying) {
    val position = rememberSmoothPosition(now)
    var dragging by remember { mutableStateOf<Float?>(null) }
    val duration = now.durationMs.coerceAtLeast(1)
    val value = dragging ?: (position().toFloat() / duration).coerceIn(0f, 1f)
    Column(Modifier.fillMaxWidth()) {
        // A 4 dp hairline; the thumb shows only while a finger is on it (design spec "Seek")
        Box(
            Modifier.fillMaxWidth().height(28.dp)
                .pointerInput(duration) {
                    detectTapGestures { o -> PlayerHub.seekTo(((o.x / size.width).coerceIn(0f, 1f) * duration).toLong()) }
                }
                .pointerInput(duration) {
                    detectHorizontalDragGestures(
                        onDragStart = { o -> dragging = (o.x / size.width).coerceIn(0f, 1f) },
                        onDragEnd = { dragging?.let { PlayerHub.seekTo((it * duration).toLong()) }; dragging = null },
                        onDragCancel = { dragging = null },
                    ) { change, _ -> dragging = (change.position.x / size.width).coerceIn(0f, 1f) }
                }
                .drawBehind {
                    val y = size.height / 2
                    val h = 4.dp.toPx()
                    drawLine(Lit.copy(alpha = 0.2f), Offset(0f, y), Offset(size.width, y), h, StrokeCap.Round)
                    drawLine(Lit, Offset(0f, y), Offset(size.width * value, y), h, StrokeCap.Round)
                    if (dragging != null) drawCircle(Lit, 8.dp.toPx(), Offset(size.width * value, y))
                }
        )
        Row(Modifier.fillMaxWidth()) {
            Text(formatTime((value * duration).toLong()), style = MaterialTheme.typography.labelMedium, color = Lit.copy(alpha = 0.7f), modifier = Modifier.weight(1f))
            Text("-" + formatTime(duration - (value * duration).toLong()), style = MaterialTheme.typography.labelMedium, color = Lit.copy(alpha = 0.7f))
        }
    }
}

/** The heart: liked songs are gold. Pushed to YouTube on the tap when signed in (Likes). */
@Composable
fun LikeButton(id: String) {
    val liked = com.lyrenne.android.library.Likes.liked.collectAsState().value.contains(id)
    IconButton(onClick = { com.lyrenne.android.library.Likes.toggle(id) }) {
        Icon(
            if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (liked) "Remove like" else "Like",
            tint = if (liked) MaterialTheme.colorScheme.primary else Lit.copy(alpha = 0.8f), modifier = Modifier.size(28.dp),
        )
    }
}

/**
 * Previous, Play, Next; the big form adds shuffle and repeat at the ends (look spec "Transport"),
 * gold with a dot when on.
 */
@Composable
fun Transport(now: NowPlaying, big: Boolean) {
    val play = if (big) 72.dp else 56.dp
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        if (big) ToggleIcon(Icons.Rounded.Shuffle, "Shuffle", now.shuffle) { PlayerHub.toggleShuffle() }
        IconButton(onClick = { PlayerHub.previous() }, modifier = Modifier.size(56.dp)) {
            Icon(Icons.Rounded.SkipPrevious, "Previous", tint = Lit, modifier = Modifier.size(36.dp))
        }
        Box(
            Modifier.size(play).clip(CircleShape).background(MaterialTheme.colorScheme.primary).clickable { PlayerHub.togglePlay() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (now.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                if (now.isPlaying) "Pause" else "Play",
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(if (big) 40.dp else 32.dp),
            )
        }
        IconButton(onClick = { PlayerHub.next() }, modifier = Modifier.size(56.dp)) {
            Icon(Icons.Rounded.SkipNext, "Next", tint = Lit, modifier = Modifier.size(36.dp))
        }
        if (big) ToggleIcon(
            if (now.repeat == com.lyrenne.android.playback.Repeat.One) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
            repeatLabel(now.repeat), now.repeat != com.lyrenne.android.playback.Repeat.Off,
        ) { PlayerHub.cycleRepeat() }
    }
}
