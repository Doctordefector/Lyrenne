package com.lyrenne.android.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.android.playback.Repeat
import com.lyrenne.android.settings.Prefs
import com.lyrenne.android.ui.components.Art
import com.lyrenne.android.ui.components.FadingArt
import com.lyrenne.android.ui.components.PAGE_FRAME_MS
import com.lyrenne.android.ui.components.floatingGlass
import com.lyrenne.android.ui.components.glass
import com.lyrenne.android.ui.components.rememberSmoothPosition
import com.lyrenne.android.ui.theme.LyrenneTokens
import com.lyrenne.android.ui.theme.TintSurface
import com.lyrenne.android.ui.theme.animatedTint
import com.lyrenne.android.ui.theme.rememberArtHues

private val Lit = Color(0xFFECE8E2)

/** The tabs under the big player. The card's Lyrics and Up next buttons open straight onto one. */
enum class PlayerTab(val label: String) { UpNext("Up next"), Lyrics("Lyrics"), Recent("Recent") }

/** The card's fourth button, picked by the listener (`Prefs.cardSlot`). */
enum class CardSlot(val label: String) {
    Lyrics("Lyrics"), UpNext("Up next"), Shuffle("Shuffle"), Repeat("Repeat");

    companion object {
        fun current(name: String) = entries.firstOrNull { it.name == name } ?: Lyrics
    }
}

/**
 * The player above the bottom bar, in its two states and no others:
 *
 * - **Card**: cover, title and like on top; a thick seek bar with a knob splitting it in two;
 *   previous, play, next and one button of the listener's choosing below. Every control is one tap.
 * - **Ticker** ([collapsed]): one line, cover, title, play and an up chevron, while a list scrolls.
 *
 * Tap the card for the full player, swipe it up for the same, sideways to skip, down to fold it to
 * the ticker. Down again on the ticker closes the song. Long press picks the fourth button.
 */
@Composable
fun PlayerCard(
    collapsed: Boolean,
    onCollapsedChange: (Boolean) -> Unit,
    onOpen: (PlayerTab?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val now by PlayerHub.state.collectAsState()
    val track = now.track ?: return
    val bg = animatedTint(rememberArtHues(track.artUrl), TintSurface.Dock)
    AnimatedContent(collapsed, transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(110)) }, label = "card", modifier = modifier) { folded ->
        if (folded) Ticker(
            now, bg, onExpand = { onCollapsedChange(false) }, onOpen = { onOpen(null) },
            // The next song starts with the whole card again
            onCloseSong = { PlayerHub.close(); onCollapsedChange(false) },
        )
        else Card(now, bg, onOpen, onFold = { onCollapsedChange(true) })
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun Card(now: NowPlaying, bg: Color, onOpen: (PlayerTab?) -> Unit, onFold: () -> Unit) {
    val track = now.track ?: return
    val slotName by Prefs.cardSlot.flow.collectAsState()
    val slot = CardSlot.current(slotName)
    var picking by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth()
            .shadow(12.dp, RoundedCornerShape(LyrenneTokens.radiusDock))
            .floatingGlass(RoundedCornerShape(LyrenneTokens.radiusDock), MaterialTheme.colorScheme.background, bg.glass())
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction("Open player") { onOpen(null); true },
                    CustomAccessibilityAction("Fold player") { onFold(); true },
                    CustomAccessibilityAction("Close the song") { PlayerHub.close(); true },
                    CustomAccessibilityAction("Choose the card's fourth button") { picking = true; true },
                )
            }
            .pointerInput(Unit) {
                // One gesture decides by its larger axis: sideways skips, up opens, down folds
                var total = Offset.Zero
                detectDragGestures(onDragStart = { total = Offset.Zero }, onDragEnd = {
                    val (dx, dy) = total
                    when {
                        kotlin.math.abs(dx) > kotlin.math.abs(dy) && dx < -120 -> PlayerHub.next()
                        kotlin.math.abs(dx) > kotlin.math.abs(dy) && dx > 120 -> PlayerHub.previous()
                        dy < -80 -> onOpen(null)
                        dy > 60 -> onFold()
                    }
                }) { change, drag -> change.consume(); total += drag }
            },
    ) {
        Row(
            Modifier.fillMaxWidth().combinedClickable(onClick = { onOpen(null) }, onLongClick = { picking = true })
                .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FadingArt(track.artUrl, Modifier.size(48.dp), resting = !now.isPlaying)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(track.title, style = MaterialTheme.typography.titleMedium, color = Lit, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, style = MaterialTheme.typography.bodyMedium, color = Lit.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            LikeButton(track.id)
        }
        CardSeek(now)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { PlayerHub.previous() }) { Icon(Icons.Rounded.SkipPrevious, "Previous", tint = Lit, modifier = Modifier.size(30.dp)) }
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).clickable { PlayerHub.togglePlay() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (now.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (now.isPlaying) "Pause" else "Play",
                    tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(30.dp),
                )
            }
            IconButton(onClick = { PlayerHub.next() }) { Icon(Icons.Rounded.SkipNext, "Next", tint = Lit, modifier = Modifier.size(30.dp)) }
            Box {
                SlotButton(slot, now, onOpen)
                DropdownMenu(picking, onDismissRequest = { picking = false }) {
                    Text("This button shows", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                    CardSlot.entries.forEach { s ->
                        DropdownMenuItem(
                            text = { Text(s.label, color = if (s == slot) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) },
                            leadingIcon = { Icon(slotIcon(s, now), null) },
                            onClick = { Prefs.cardSlot.set(s.name); picking = false },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SlotButton(slot: CardSlot, now: NowPlaying, onOpen: (PlayerTab?) -> Unit) {
    val on = when (slot) {
        CardSlot.Shuffle -> now.shuffle
        CardSlot.Repeat -> now.repeat != Repeat.Off
        else -> false
    }
    val label = when (slot) {
        CardSlot.Repeat -> repeatLabel(now.repeat)
        else -> slot.label
    }
    IconButton(onClick = {
        when (slot) {
            CardSlot.Lyrics -> onOpen(PlayerTab.Lyrics)
            CardSlot.UpNext -> onOpen(PlayerTab.UpNext)
            CardSlot.Shuffle -> PlayerHub.toggleShuffle()
            CardSlot.Repeat -> PlayerHub.cycleRepeat()
        }
    }) {
        Icon(slotIcon(slot, now), label, tint = if (on) MaterialTheme.colorScheme.primary else Lit, modifier = Modifier.size(26.dp))
    }
}

private fun slotIcon(slot: CardSlot, now: NowPlaying): ImageVector = when (slot) {
    CardSlot.Lyrics -> Icons.Rounded.Lyrics
    CardSlot.UpNext -> Icons.Rounded.QueueMusic
    CardSlot.Shuffle -> Icons.Rounded.Shuffle
    CardSlot.Repeat -> if (now.repeat == Repeat.One) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat
}

/**
 * The seek bar that splits the card: 4 dp thick with a knob always showing, so it reads as
 * something to drag. Taller than it looks, for a thumb.
 */
@Composable
private fun CardSeek(now: NowPlaying) {
    val position = rememberSmoothPosition(now, PAGE_FRAME_MS)
    var dragging by remember { mutableStateOf<Float?>(null) }
    val duration = now.durationMs.coerceAtLeast(1)
    val gold = MaterialTheme.colorScheme.primary
    Box(
        Modifier.fillMaxWidth().height(22.dp).padding(horizontal = 16.dp)
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction("Back 10 seconds") { PlayerHub.seekBy(-10_000); true },
                    CustomAccessibilityAction("Forward 10 seconds") { PlayerHub.seekBy(10_000); true },
                )
            }
            .pointerInput(duration) { detectTapGestures { o -> PlayerHub.seekTo(((o.x / size.width).coerceIn(0f, 1f) * duration).toLong()) } }
            .pointerInput(duration) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> dragging = (o.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = { dragging?.let { PlayerHub.seekTo((it * duration).toLong()) }; dragging = null },
                    onDragCancel = { dragging = null },
                ) { change, _ -> change.consume(); dragging = (change.position.x / size.width).coerceIn(0f, 1f) }
            }
            .drawBehind {
                val v = dragging ?: (position().toFloat() / duration).coerceIn(0f, 1f)
                val y = size.height / 2
                val h = 4.dp.toPx()
                drawLine(Lit.copy(alpha = 0.22f), Offset(0f, y), Offset(size.width, y), h, StrokeCap.Round)
                drawLine(gold, Offset(0f, y), Offset(size.width * v, y), h, StrokeCap.Round)
                drawCircle(gold, (if (dragging != null) 8 else 6).dp.toPx(), Offset(size.width * v, y))
            }
    )
}

/** The folded player: one line that keeps the song in view without covering the list. */
@Composable
private fun Ticker(now: NowPlaying, bg: Color, onExpand: () -> Unit, onOpen: () -> Unit, onCloseSong: () -> Unit) {
    val track = now.track ?: return
    // Follows the finger down and fades, so closing the song is seen coming and can be taken back
    var pulled by remember { mutableFloatStateOf(0f) }
    Row(
        Modifier.fillMaxWidth().height(44.dp)
            .graphicsLayer { translationY = pulled; alpha = 1f - (pulled / (size.height * 2)).coerceIn(0f, 0.8f) }
            .shadow(8.dp, CircleShape).floatingGlass(CircleShape, MaterialTheme.colorScheme.background, bg.glass())
            .semantics { customActions = listOf(CustomAccessibilityAction("Close the song") { onCloseSong(); true }) }
            .clickable(onClickLabel = "Show the player card", onClick = onExpand)
            .pointerInput(Unit) {
                // Same as the card: sideways skips, up opens. Down closes the song
                var total = Offset.Zero
                detectDragGestures(
                    onDragStart = { total = Offset.Zero },
                    onDragCancel = { pulled = 0f },
                    onDragEnd = {
                        val (dx, dy) = total
                        pulled = 0f
                        when {
                            kotlin.math.abs(dx) > kotlin.math.abs(dy) && dx < -120 -> PlayerHub.next()
                            kotlin.math.abs(dx) > kotlin.math.abs(dy) && dx > 120 -> PlayerHub.previous()
                            kotlin.math.abs(dx) > kotlin.math.abs(dy) -> {}
                            dy < -60 -> onOpen()
                            dy > 40.dp.toPx() -> onCloseSong()
                        }
                    },
                ) { change, drag ->
                    change.consume()
                    total += drag
                    pulled = if (total.y > kotlin.math.abs(total.x)) total.y else 0f
                }
            }
            .padding(start = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Art(track.artUrl, Modifier.size(30.dp), CircleShape)
        Spacer(Modifier.width(10.dp))
        Text(
            "${track.title} · ${track.artist}", style = MaterialTheme.typography.labelLarge, color = Lit,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        IconButton(onClick = { PlayerHub.togglePlay() }, modifier = Modifier.size(40.dp)) {
            Icon(if (now.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (now.isPlaying) "Pause" else "Play", tint = Lit)
        }
        Icon(Icons.Rounded.KeyboardArrowUp, null, tint = Lit.copy(alpha = 0.7f), modifier = Modifier.padding(end = 6.dp).size(22.dp))
    }
}
