package com.lyrenne.desktop.db

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Ids of the downloaded songs, kept for the life of the app. A screen used to start from an empty
 * set and query again on every visit, so its download mark appeared late.
 */
object DownloadedIds {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val flow: StateFlow<Set<String>> by lazy {
        DatabaseHelper.getDownloadedSongs()
            .map { songs -> songs.mapTo(HashSet()) { it.id } as Set<String> }
            .stateIn(
                scope,
                SharingStarted.Eagerly,
                // Read once up front, so even the first screen to ask is right on its first frame
                DatabaseHelper.getDownloadedSongsOnce().mapTo(HashSet()) { it.id },
            )
    }
}
