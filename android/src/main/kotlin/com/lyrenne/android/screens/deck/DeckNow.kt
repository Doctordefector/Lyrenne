package com.lyrenne.android.screens.deck

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.ui.components.Art
import com.lyrenne.android.ui.player.LyricsList
import com.lyrenne.android.ui.player.SeekBar
import com.lyrenne.android.ui.player.Transport
import com.lyrenne.android.ui.theme.LyrenneText
import com.lyrenne.android.ui.theme.LyrenneTokens

private val Lit = Color(0xFFECE8E2)

/**
 * The deck's first page, everything at a glance on a handheld's bottom screen: cover, song and
 * controls on the left, the lyrics being sung on the right. On a screen taller than wide (a
 * Retroid in portrait) the two stack instead.
 */
@Composable
internal fun DeckNow(now: NowPlaying, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        val wide = maxWidth > maxHeight
        val artWide = min(maxHeight * 0.45f, 260.dp)
        val artTall = min(maxWidth * 0.5f, 240.dp)
        if (wide) {
            Row(Modifier.fillMaxWidth().fillMaxHeight().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                SongColumn(now, Modifier.weight(0.42f), artMax = artWide)
                Spacer(Modifier.size(20.dp))
                LyricsList(now, LyrenneText.lyricsCard, Modifier.weight(0.58f).fillMaxHeight(), sidePadding = 8.dp)
            }
        } else {
            Column(Modifier.fillMaxWidth().fillMaxHeight().padding(20.dp)) {
                SongColumn(now, Modifier.fillMaxWidth(), artMax = artTall)
                LyricsList(now, LyrenneText.lyricsCard, Modifier.weight(1f).fillMaxWidth(), sidePadding = 8.dp)
            }
        }
    }
}

@Composable
private fun SongColumn(now: NowPlaying, modifier: Modifier, artMax: androidx.compose.ui.unit.Dp) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Art(
            now.track?.artUrl,
            Modifier.size(artMax).shadow(24.dp, RoundedCornerShape(LyrenneTokens.radiusCard)),
            RoundedCornerShape(LyrenneTokens.radiusCard),
        )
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
