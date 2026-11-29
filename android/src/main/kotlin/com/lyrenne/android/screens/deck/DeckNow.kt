package com.lyrenne.android.screens.deck

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.lyrenne.android.playback.NowPlaying
import com.lyrenne.android.ui.player.SideBySidePlayer

/**
 * The deck's first page: the same side-by-side player Lyrenne shows on any landscape screen, so
 * the deck and the app opened on the bottom screen look identical, plus the deck's own Close and
 * Back-to-main buttons in the corner.
 */
@Composable
internal fun DeckNow(now: NowPlaying, modifier: Modifier = Modifier) {
    Box(modifier) {
        SideBySidePlayer(now, Modifier.fillMaxSize())
        DeckButtons(Modifier.align(Alignment.TopEnd))
    }
}
