package com.lyrenne.desktop.download

import com.lyrenne.desktop.AppPaths
import timber.log.Timber
import java.io.File

/**
 * Which songs a YouTube playlist holds, as of the last time all its pages were loaded. The
 * database keeps only the count, and the library list needs the ids to show what is on disk.
 */
object PlaylistSongIds {
    private fun file(playlistId: String) = File(
        File(AppPaths.dataDir, "playlist-songs"),
        DownloadManager.sanitizeFilename(playlistId.removePrefix("VL")) + ".txt"
    )

    fun save(playlistId: String, songIds: List<String>) {
        runCatching { AppPaths.writeAtomic(file(playlistId), songIds.distinct().joinToString("\n")) }
            .onFailure { Timber.w("Could not save the songs of $playlistId: ${it.message}") }
    }

    fun load(playlistId: String): List<String> = runCatching {
        file(playlistId).takeIf { it.exists() }?.readLines()?.filter { it.isNotBlank() }
    }.getOrNull().orEmpty()
}
