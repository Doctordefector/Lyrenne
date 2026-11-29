package com.lyrenne.android.playback

/**
 * One controller item reduced to plain values. MediaItem drags in android.net.Uri, so the queue is
 * built from these and the mapping runs in a plain JVM test.
 */
internal data class QueueEntry(
    val mediaId: String,
    val title: String?,
    val artist: String?,
    val artUrl: String?,
)

/**
 * The controller's items as Tracks. The Track Lyrenne queued wins when it is known (it carries the
 * duration and the cleaned-up artist list); items someone else queued, such as the system's
 * playback resumption after a restart, fall back to their own metadata.
 */
internal fun queueTracks(entries: List<QueueEntry>, known: Map<String, Track>): List<Track> =
    entries.map { e ->
        known[e.mediaId] ?: Track(
            id = e.mediaId,
            title = e.title.orEmpty(),
            artist = e.artist.orEmpty(),
            artUrl = e.artUrl,
            durationMs = 0,
        )
    }

/** The controller's index when it points into the queue, -1 otherwise (empty queue, stale index). */
internal fun queueIndexOf(index: Int, queueSize: Int): Int = if (index in 0 until queueSize) index else -1
