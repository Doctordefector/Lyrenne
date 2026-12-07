package com.lyrenne.android.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lyrenne.android.ui.theme.LyrenneTokens

/** Album art with the placeholder tone behind it while it loads. */
@Composable
fun Art(url: String?, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(LyrenneTokens.radiusSmall)) {
    AsyncImage(
        model = url,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
    )
}

/** The section heading over a shelf, with an optional gold "More". */
@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier, actionLabel: String = "More", onMore: (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(horizontal = LyrenneTokens.gutter), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (onMore != null) {
            Text(
                actionLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clip(CircleShape).clickable(onClick = onMore).padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

/** A pill: filter, tab or mood. Selected is the primaryContainer family with gold text. */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun Pill(text: String, selected: Boolean, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer
    val fg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = fg,
        maxLines = 1,
        modifier = Modifier.clip(CircleShape).background(bg).combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
    )
}

/**
 * Every song row. 60 tall, art 48; the playing row shows the gold equalizer over its art. With
 * [onMore] it ends in a ⋮ that a long press also opens; [downloaded] puts the gold "on this phone"
 * mark before the artist.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun SongRow(
    title: String,
    subtitle: String,
    artUrl: String?,
    playing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: String? = null,
    downloaded: Boolean = false,
    onMore: (() -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth().height(LyrenneTokens.rowHeight)
            .combinedClickable(onClick = onClick, onLongClick = onMore)
            .padding(start = LyrenneTokens.gutter, end = if (onMore != null) 4.dp else LyrenneTokens.gutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            Art(artUrl, Modifier.size(48.dp))
            if (playing) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(LyrenneTokens.radiusSmall)).background(Color.Black.copy(alpha = 0.45f)))
                Equalizer(Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (downloaded) { DownloadedMark(); Spacer(Modifier.width(6.dp)) }
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            Text(trailing, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onMore != null) MoreButton(onClick = onMore)
    }
}

/** Three gold bars bouncing out of step: "this one is playing". */
@Composable
fun Equalizer(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    val t = rememberInfiniteTransition(label = "eq")
    val bars = listOf(520, 380, 450).map { ms ->
        t.animateFloat(0.25f, 1f, infiniteRepeatable(tween(ms), RepeatMode.Reverse), label = "bar")
    }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
        bars.forEach { h ->
            val v by h
            Box(Modifier.weight(1f).fillMaxHeight().graphicsLayer { scaleY = v; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f) }
                .clip(RoundedCornerShape(2.dp)).background(color))
        }
    }
}

/** A shelf tile: 156 wide, square art (round for artists), two-line title, one-line subtitle. */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun MediaTile(title: String, subtitle: String?, artUrl: String?, round: Boolean, onClick: () -> Unit, width: Dp = LyrenneTokens.tileWidth, onLongClick: (() -> Unit)? = null) {
    Column(Modifier.width(width).clip(RoundedCornerShape(LyrenneTokens.radiusCard)).combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
        Art(
            artUrl,
            Modifier.fillMaxWidth().aspectRatio(1f),
            if (round) CircleShape else RoundedCornerShape(LyrenneTokens.radiusCard),
        )
        Spacer(Modifier.height(8.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (!subtitle.isNullOrBlank()) {
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A quick-grid tile: art on the left edge, two-line title, on a card. */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun QuickTile(title: String, artUrl: String?, playing: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null) {
    Row(
        modifier.height(LyrenneTokens.rowHeight).clip(RoundedCornerShape(LyrenneTokens.radiusCard))
            .background(MaterialTheme.colorScheme.surfaceContainer).combinedClickable(onClick = onClick, onLongClick = onLongClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Art(artUrl, Modifier.size(LyrenneTokens.rowHeight), RoundedCornerShape(topStart = LyrenneTokens.radiusCard, bottomStart = LyrenneTokens.radiusCard))
            if (playing) Equalizer(Modifier.size(18.dp))
        }
        Text(
            title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp),
            color = if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** Placeholder shapes while a screen loads. */
@Composable
fun Skeleton(modifier: Modifier) {
    val t = rememberInfiniteTransition(label = "skeleton")
    val a by t.animateFloat(0.5f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "a")
    Box(modifier.clip(RoundedCornerShape(LyrenneTokens.radiusCard)).graphicsLayer { alpha = a }.background(MaterialTheme.colorScheme.surfaceContainerHigh))
}

fun formatTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

/**
 * Two to four choices side by side: an outlined capsule track, the picked choice a gold capsule
 * that slides to the one tapped. For settings with a few named options, in place of a dropdown or
 * a switch per option: every choice is visible and one tap away.
 */
@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier.fillMaxWidth().height(44.dp).clip(CircleShape).background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant, CircleShape).padding(4.dp),
    ) {
        val segment = maxWidth / options.size.coerceAtLeast(1)
        val x by androidx.compose.animation.core.animateDpAsState(segment * selected.coerceAtLeast(0), androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 500f), label = "thumb")
        if (selected in options.indices) Box(Modifier.offset(x = x).width(segment).fillMaxHeight().clip(CircleShape).background(colors.primary))
        Row(Modifier.fillMaxSize()) {
            options.forEachIndexed { i, label ->
                val on = i == selected
                Box(
                    Modifier.weight(1f).fillMaxHeight().clip(CircleShape)
                        .semantics { this.selected = on; role = Role.Tab }
                        .clickable { onSelect(i) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (on) colors.onPrimary else colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * Lyrenne's buttons: capsules, flat, the brand doing the work instead of Material's defaults.
 * [primary]: gold with a soft gold-to-bronze wash top to bottom, dark text; one per screen.
 * Otherwise: a dark capsule with a thin gold hairline, light text, gold icon. Both shrink a touch
 * while pressed and fade when disabled. [compact] is the 40 dp size for rows of small actions.
 */
@Composable
fun LyrenneButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    primary: Boolean = false,
    compact: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val press = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.96f else 1f, androidx.compose.animation.core.spring(stiffness = 800f), label = "press")
    val fill = if (primary) androidx.compose.ui.graphics.Brush.verticalGradient(listOf(colors.primary, Color(0xFFD2A867)))
    else androidx.compose.ui.graphics.SolidColor(colors.surfaceContainerHigh)
    Row(
        modifier.height(if (compact) 40.dp else 52.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else 0.45f }
            .clip(CircleShape).background(fill)
            .then(if (primary) Modifier else Modifier.border(1.dp, colors.primary.copy(alpha = 0.32f), CircleShape))
            .clickable(interactionSource = press, indication = androidx.compose.material3.ripple(), enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (compact) 16.dp else 24.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            androidx.compose.material3.Icon(icon, null, tint = if (primary) colors.onPrimary else colors.primary, modifier = Modifier.size(if (compact) 18.dp else 22.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = if (compact) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium, color = if (primary) colors.onPrimary else colors.onSurface, maxLines = 1)
    }
}
