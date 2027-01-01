package com.lyrenne.desktop.ui.components

import com.lyrenne.desktop.playback.SongInfo

/**
 * Places in [songs] of every song listed more than once. Matched on title and artist, so two
 * uploads of one song count too.
 */
internal fun duplicatePositions(songs: List<SongInfo>): Set<Int> =
    songs.indices
        .groupBy { duplicateKey(songs[it]) }
        .values
        .filter { it.size > 1 }
        .flatten()
        .toSet()

/** The line under a song's title, saying so when it is a duplicate. */
internal fun duplicateSubtitle(song: SongInfo, duplicate: Boolean) =
    if (duplicate) "Duplicate • ${song.artist}" else song.artist

/** Equal for two copies of a song, and sorts them next to each other. */
internal fun duplicateKey(song: SongInfo) = song.title.trim().lowercase() + "\n" + song.artist.trim().lowercase()
