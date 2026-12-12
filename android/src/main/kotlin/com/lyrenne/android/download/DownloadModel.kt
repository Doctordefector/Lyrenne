package com.lyrenne.android.download

import com.lyrenne.android.playback.Track
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A [Track] as it is written to disk. */
@Serializable
data class SavedTrack(
    val id: String,
    val title: String,
    val artist: String,
    val artUrl: String? = null,
    val durationMs: Long = 0,
) {
    fun toTrack() = Track(id, title, artist, artUrl, durationMs)

    companion object {
        fun of(t: Track) = SavedTrack(t.id, t.title, t.artist, t.artUrl, t.durationMs)
    }
}

/** A finished download: the song, its file (absolute path), its size and when it landed. */
@Serializable
data class DownloadedSong(val track: SavedTrack, val path: String, val bytes: Long, val addedAt: Long)

/**
 * Everything Downloads keeps across restarts in one small JSON file: what is on disk, and what is
 * still waiting, so a queue cut short by a reboot or a killed app picks up where it was.
 */
@Serializable
data class DownloadsFile(
    val done: List<DownloadedSong> = emptyList(),
    val queue: List<SavedTrack> = emptyList(),
    /** Songs that ran out of retries, kept so they do not vanish on a restart. */
    val failed: List<SavedTrack> = emptyList(),
)

/** A song in the download queue, as the Downloads tab shows it. */
sealed interface DownloadStatus {
    data object Waiting : DownloadStatus
    /** [progress] 0..1, or negative while the size is not known yet. */
    data class Running(val progress: Float) : DownloadStatus
    data class Failed(val message: String) : DownloadStatus
}

data class ActiveDownload(val track: Track, val status: DownloadStatus)

/**
 * The rules of the download queue, pure so they are unit tested. The same rules as the desktop's
 * DownloadManager where they apply (partial naming, retries, the range parameter).
 */
object DownloadRules {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** Attempts per song before it parks as failed, and the wait before each retry. */
    val retryDelaysMs = listOf(2_000L, 5_000L, 15_000L)

    /** Songs at once. Two keeps the phone responsive and stays well clear of looking like a bot. */
    const val PARALLEL = 2

    /** Bytes per request. YouTube's CDN throttles one long request; ranged chunks are not. */
    const val CHUNK = 4L * 1024 * 1024

    /**
     * The songs from [tracks] worth queueing: not already downloaded, not already queued, each once,
     * in the order given.
     */
    fun toQueue(tracks: List<Track>, done: Set<String>, active: Set<String>): List<Track> {
        val seen = HashSet<String>()
        return tracks.filter { it.id !in done && it.id !in active && seen.add(it.id) }
    }

    /**
     * A partial file's name. The byte count in it is the whole safety mechanism of resuming: a
     * partial can only ever be matched to the stream it came from, so a re-resolve that hands back
     * a different encoding finds no file and starts clean, instead of appending one encoding to
     * another and producing a valid-looking file of two unrelated halves.
     */
    fun partialName(id: String, contentLength: Long) = "$id-$contentLength.part"

    /** File extension for a stream's mime type (`audio/webm; codecs="opus"`, `audio/mp4; ...`). */
    fun extension(mimeType: String?): String = when {
        mimeType == null -> "m4a"
        mimeType.startsWith("audio/webm") -> "webm"
        mimeType.startsWith("audio/mp4") -> "m4a"
        else -> "m4a"
    }

    /** The URL for bytes [from]..[to] (inclusive), using YouTube's `range` parameter. */
    fun rangedUrl(url: String, from: Long, to: Long): String {
        val sep = if ('?' in url) '&' else '?'
        return "$url${sep}range=$from-$to"
    }

    /** The chunk after [offset] of a [total]-byte stream, as an inclusive range. */
    fun nextChunk(offset: Long, total: Long): LongRange = offset..minOf(offset + CHUNK, total) - 1

    /** "1.2 GB", "340 MB", "12 KB". */
    fun size(bytes: Long): String = when {
        bytes >= 1L shl 30 -> "%.1f GB".format(java.util.Locale.ROOT, bytes / (1L shl 30).toDouble())
        bytes >= 1L shl 20 -> "%d MB".format(bytes shr 20)
        else -> "%d KB".format((bytes shr 10).coerceAtLeast(if (bytes > 0) 1 else 0))
    }

    /**
     * Where a whole collection stands: none of it downloaded, some on the way, or all of it on the
     * phone. Drives the collection page's download button.
     */
    fun collectionState(ids: List<String>, done: Set<String>, working: Set<String>, failed: Set<String> = emptySet()): CollectionDownload {
        if (ids.isEmpty()) return CollectionDownload.None
        val rest = ids.filter { it !in done }
        return when {
            rest.isEmpty() -> CollectionDownload.All
            // Only this collection's own download: a few of its songs queued by another playlist
            // they share leave its button a plain Download for the rest
            rest.any { it !in working && it !in failed } -> CollectionDownload.None
            rest.any { it in working } -> CollectionDownload.Working(ids.count { it in done }.toFloat() / ids.size)
            else -> CollectionDownload.Failed(rest.size)
        }
    }
}

sealed interface CollectionDownload {
    data object None : CollectionDownload
    data class Working(val doneShare: Float) : CollectionDownload
    /** Nothing on its way, but [count] songs ran out of retries. */
    data class Failed(val count: Int) : CollectionDownload
    data object All : CollectionDownload
}
