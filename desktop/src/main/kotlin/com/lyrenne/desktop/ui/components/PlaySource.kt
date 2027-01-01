package com.lyrenne.desktop.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.lyrenne.desktop.playback.DesktopPlayer

/** Names for the list a queue was started from. */
object PlaySource {
    fun playlist(id: String) = "playlist:${id.removePrefix("VL")}"
    fun auto(type: String) = "auto:$type"
}

/** The list playing now, or null once autoplay has carried on past it. */
@Composable
fun DesktopPlayer.activeSource(): String? {
    val source by select { if (it.currentSong == null || it.currentSong.fromAutoplay) null else it.sourceId }
    return source
}

/** Null when [source] is not the active list; otherwise true while playing, false while paused. */
@Composable
fun DesktopPlayer.playingFrom(source: String): Boolean? {
    val active = activeSource()
    val isPlaying by select { it.isPlaying }
    return if (active == source) isPlaying else null
}
