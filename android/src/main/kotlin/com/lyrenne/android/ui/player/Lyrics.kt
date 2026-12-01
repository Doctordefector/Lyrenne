package com.lyrenne.android.ui.player

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lyrenne.android.lyrics.LyricsRepository
import com.lyrenne.android.lyrics.lineAt
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.playback.PlayerHub
import com.lyrenne.desktop.lyrics.LyricLine
import kotlinx.coroutines.delay

private val Lit = Color(0xFFECE8E2)

/**
 * One lyric line with karaoke fill: words already sung are bright, the word being sung fills
 * letter by letter, the rest is [dim]. Lines without word timing light up whole. Only the current
 * line reads the smooth clock, so only it recomposes per frame.
 */
@Composable
fun KaraokeLine(line: LyricLine, position: () -> Long, isCurrent: Boolean, dim: Color, style: TextStyle, modifier: Modifier = Modifier) {
    val words = line.words
    if (!isCurrent || words.isNullOrEmpty()) {
        Text(line.text.ifBlank { "♪" }, style = style, color = if (isCurrent) Lit else dim, modifier = modifier)
        return
    }
    val pos = position()
    val text = buildAnnotatedString {
        words.forEachIndexed { i, w ->
            val word = w.text
            when {
                pos >= w.endMs -> withStyle(SpanStyle(color = Lit)) { append(word) }
                pos <= w.startMs -> withStyle(SpanStyle(color = dim)) { append(word) }
                else -> {
                    val f = ((pos - w.startMs).toFloat() / (w.endMs - w.startMs).coerceAtLeast(1)).coerceIn(0f, 1f)
                    val cut = (word.length * f).toInt()
                    withStyle(SpanStyle(color = Lit)) { append(word.substring(0, cut)) }
                    withStyle(SpanStyle(color = dim)) { append(word.substring(cut)) }
                }
            }
            if (i < words.lastIndex && !word.endsWith(" ")) append(" ")
        }
    }
    Text(text, style = style, modifier = modifier)
}

/**
 * The synced lyrics list, full screen and in the player's lyrics card alike. The current line is
 * held a third of the way down; touching the list stops
 * the follow, and it springs back after 4 s of quiet. Tap a line to seek there.
 */
@Composable
fun LyricsList(now: NowPlaying, style: TextStyle, modifier: Modifier = Modifier, sidePadding: Dp = 28.dp) {
    val lyrics by LyricsRepository.state.collectAsState()
    LaunchedEffect(now.track?.id) { LyricsRepository.request(now.track) }
    val lines = lyrics.lines?.takeIf { lyrics.songId == now.track?.id }
    if (lines.isNullOrEmpty()) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text(
                when {
                    now.track == null -> ""
                    lyrics.loading -> "Finding lyrics..."
                    else -> "No synced lyrics for this one"
                },
                style = MaterialTheme.typography.titleMedium,
                color = Lit.copy(alpha = 0.6f),
            )
        }
        return
    }
    if (!lyrics.synced) {
        // Plain lyrics: readable static text, nothing lit or followed, and said so
        LazyColumn(modifier, contentPadding = PaddingValues(vertical = 24.dp)) {
            item {
                Text("Not synced", style = MaterialTheme.typography.labelMedium, color = Lit.copy(alpha = 0.6f), modifier = Modifier.padding(horizontal = sidePadding, vertical = 8.dp))
            }
            itemsIndexed(lines) { _, line ->
                Text(line.text, style = style, color = Lit.copy(alpha = 0.85f), modifier = Modifier.padding(horizontal = sidePadding, vertical = 6.dp))
            }
        }
        return
    }
    val position = com.lyrenne.android.ui.components.rememberSmoothPosition(now)
    val current by remember(lines) { derivedStateOf { lines.lineAt(position()) } }
    val romanize by com.lyrenne.android.settings.Prefs.lyricsRomanize.flow.collectAsState()
    val list = rememberLazyListState()
    val dragged by list.interactionSource.collectIsDraggedAsState()
    var lastTouch by remember { mutableLongStateOf(0L) }
    LaunchedEffect(dragged) { if (dragged) lastTouch = System.currentTimeMillis() }
    LaunchedEffect(current, lastTouch) {
        val idle = System.currentTimeMillis() - lastTouch
        if (idle < 4000) delay(4000 - idle)
        if (current < 0) return@LaunchedEffect
        val target = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == current }
        if (target != null) {
            val anchor = list.layoutInfo.viewportSize.height / 3
            list.animateScrollBy((target.offset - anchor).toFloat(), spring(stiffness = Spring.StiffnessLow))
        } else {
            list.scrollToItem(current, -list.layoutInfo.viewportSize.height / 3)
        }
    }
    BoxWithConstraints(modifier) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(top = maxHeight / 3, bottom = maxHeight / 2)) {
            itemsIndexed(lines) { i, line ->
                val dim = if (i < current) Lit.copy(alpha = 0.4f) else Lit.copy(alpha = 0.6f)
                Column(
                    Modifier.fillMaxWidth().clickable { PlayerHub.seekTo(line.timeMs) }
                        .padding(horizontal = sidePadding, vertical = 10.dp)
                ) {
                    KaraokeLine(line, position, i == current, dim, style)
                    if (romanize) Romanized(lyrics.romanized[line.text], style, if (i == current) Lit.copy(alpha = 0.8f) else dim)
                    line.background.forEach { bg ->
                        Text(bg.text, style = style.copy(fontSize = style.fontSize * 0.7f, lineHeight = style.lineHeight * 0.7f), color = dim)
                    }
                }
            }
        }
    }
}

/** A line's romanized reading under it: 60% of the line, italic, medium weight (look spec). */
@Composable
fun Romanized(text: String?, lineStyle: TextStyle, color: Color) {
    if (text == null) return
    Text(
        text, color = color,
        style = lineStyle.copy(
            fontSize = lineStyle.fontSize * 0.6f, lineHeight = lineStyle.lineHeight * 0.6f,
            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
        ),
    )
}

/**
 * The four live lines on the player's lyrics card, and which of them is being sung. Plain lyrics
 * give their first four lines and -1 (none lit). Null when there is nothing to show.
 */
@Composable
fun lyricsWindow(now: NowPlaying): Pair<List<LyricLine>, Int>? {
    val lyrics by LyricsRepository.state.collectAsState()
    LaunchedEffect(now.track?.id) { LyricsRepository.request(now.track) }
    val lines = lyrics.lines?.takeIf { lyrics.songId == now.track?.id && it.isNotEmpty() } ?: return null
    if (!lyrics.synced) return lines.take(4) to -1
    val cur = lines.lineAt(now.positionMs).coerceAtLeast(0)
    val start = (cur - 1).coerceAtLeast(0)
    return lines.subList(start, (start + 4).coerceAtMost(lines.size)) to (cur - start)
}
