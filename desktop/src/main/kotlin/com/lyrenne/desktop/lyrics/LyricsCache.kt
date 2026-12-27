package com.lyrenne.desktop.lyrics

import com.lyrenne.desktop.AppPaths
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.security.MessageDigest

/**
 * Lyrics the automatic lookup found, so playing a song again asks nobody.
 *
 * One small file per song in the cache folder, so Clear Cache covers it and backups leave it out,
 * unlike [LyricsOverrides], which holds what the user chose. Misses are not kept: a source that was
 * down would otherwise leave a song without lyrics.
 */
internal object LyricsCache {
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    private const val TIMED_KEPT_MS = 90 * DAY_MS

    /** Shorter, because a timed version may turn up. */
    private const val PLAIN_KEPT_MS = 7 * DAY_MS

    @Serializable
    private data class Entry(val source: String, val text: String)

    private val json = Json { ignoreUnknownKeys = true }

    /** Overridable for tests. */
    internal var dir: File = File(AppPaths.cacheDir, "lyrics")

    fun get(songId: String, now: Long = System.currentTimeMillis()): LyricsCandidate? {
        val file = fileFor(songId)
        if (!file.isFile) return null
        return try {
            val entry = json.decodeFromString(Entry.serializer(), file.readText())
            val candidate = LyricsCandidate(entry.source, entry.text)
            val kept = if (candidate.isSynced) TIMED_KEPT_MS else PLAIN_KEPT_MS
            candidate.takeIf { now - file.lastModified() <= kept }
        } catch (e: Exception) {
            Timber.w("Could not read cached lyrics, looking them up again: ${e.message}")
            null
        }
    }

    fun put(songId: String, candidate: LyricsCandidate) {
        try {
            dir.mkdirs()
            fileFor(songId).writeText(json.encodeToString(Entry.serializer(), Entry(candidate.source, candidate.text)))
        } catch (e: Exception) {
            Timber.w("Could not cache lyrics: ${e.message}")
        }
    }

    fun remove(songId: String) {
        fileFor(songId).delete()
    }

    /** Deletes what is too old to be used, so songs played once do not pile up. */
    fun prune(now: Long = System.currentTimeMillis()) {
        dir.listFiles()?.forEach { if (it.isFile && now - it.lastModified() > TIMED_KEPT_MS) it.delete() }
    }

    /** Hashed, because the id of a local file is not a safe file name. */
    private fun fileFor(songId: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(songId.toByteArray())
        return File(dir, hash.joinToString("") { "%02x".format(it) } + ".json")
    }
}
