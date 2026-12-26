package com.lyrenne.desktop.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Turns inside a play button while the next song's stream is on its way, so a press on Next is seen
 * to have landed (issue #37). A wait too short to notice shows nothing rather than a flicker.
 */
@Composable
internal fun LoadingRing(loading: Boolean, size: Dp, color: Color = LocalContentColor.current) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(loading) {
        if (loading) delay(150)
        shown = loading
    }
    if (shown) CircularProgressIndicator(Modifier.size(size), color = color, strokeWidth = 2.dp)
}
