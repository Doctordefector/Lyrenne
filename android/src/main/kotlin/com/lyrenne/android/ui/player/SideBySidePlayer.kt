package com.lyrenne.android.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.ui.components.Art
import com.lyrenne.android.ui.theme.LyrenneText
import com.lyrenne.android.ui.theme.LyrenneTokens

private val Lit = Color(0xFFECE8E2)

/**
 * The player for any screen wider than tall: cover, song and controls on the left, the lyrics
 * being sung on the right. One composable for every such place (Now Playing on a landscape
 * screen, Lyrenne opened on a Thor's bottom screen, the deck's Now page), so they always look
 * the same. On a screen taller than wide the two stack.
 */
@Composable
fun SideBySidePlayer(now: NowPlaying, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        val wide = maxWidth > maxHeight
        val artWide = min(maxHeight * 0.45f, 260.dp)
        val artTall = min(maxWidth * 0.5f, 240.dp)
        if (wide) {
            Row(Modifier.fillMaxSize().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                SongColumn(now, Modifier.weight(0.42f), artWide)
                Spacer(Modifier.size(20.dp))
                LyricsList(now, LyrenneText.lyricsCard, Modifier.weight(0.58f).fillMaxHeight(), sidePadding = 8.dp)
            }
        } else {
            Column(Modifier.fillMaxSize().padding(20.dp)) {
                SongColumn(now, Modifier.fillMaxWidth(), artTall)
                LyricsList(now, LyrenneText.lyricsCard, Modifier.weight(1f).fillMaxWidth(), sidePadding = 8.dp)
            }
        }
    }
}

@Composable
private fun SongColumn(now: NowPlaying, modifier: Modifier, art: Dp) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Art(now.track?.artUrl, Modifier.size(art).shadow(24.dp, RoundedCornerShape(LyrenneTokens.radiusCard)), RoundedCornerShape(LyrenneTokens.radiusCard))
        Spacer(Modifier.height(16.dp))
        Text(now.track?.title ?: "Nothing playing", style = MaterialTheme.typography.titleLarge, color = Lit, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(now.track?.artist.orEmpty(), style = MaterialTheme.typography.bodyLarge, color = Lit.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        now.error?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, maxLines = 2, modifier = Modifier.padding(top = 4.dp))
        }
        Spacer(Modifier.height(8.dp))
        SeekBar(now)
        Transport(now, big = true)
    }
}
