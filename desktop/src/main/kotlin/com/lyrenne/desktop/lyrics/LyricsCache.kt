package com.lyrenne.desktop.lyrics

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.security.MessageDigest

/**
 * Lyrics the automatic lookup found, so playing a song again asks nobody.
 *
 * One small file per song in the cache folder, so Clear Cache covers it and backups leave it out,
 * unlike the lyrics somebody chose by hand. Misses are not kept: a source that was
 * down would otherwise leave a song without lyrics. The Android app compiles this file too.
 */
internal object LyricsCache {
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    private const val TIMED_KEPT_MS = 90 * DAY_MS

    /** Shorter, because a timed version may turn up. */
    private const val PLAIN_KEPT_MS = 7 * DAY_MS

    @Serializable
    private data class Entry(val source: String, val text: String)

    private val json = Json { ignoreUnknownKeys = true }

    /** Null until [open], and then nothing is kept. */
    internal var dir: File? = null

    /** Keeps lyrics in [folder], unless a test already chose another. */
    fun open(folder: File) {
        if (dir == null) dir = folder
    }

    fun get(songId: String, now: Long = System.currentTimeMillis()): LyricsCandidate? {
        val file = fileFor(songId)?.takeIf { it.isFile } ?: return null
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
        val file = fileFor(songId) ?: return
        try {
            file.parentFile?.mkdirs()
            file.writeText(json.encodeToString(Entry.serializer(), Entry(candidate.source, candidate.text)))
        } catch (e: Exception) {
            Timber.w("Could not cache lyrics: ${e.message}")
        }
    }

    fun remove(songId: String) {
        fileFor(songId)?.delete()
    }

    /** Deletes what is too old to be used, so songs played once do not pile up. */
    fun prune(now: Long = System.currentTimeMillis()) {
        dir?.listFiles()?.forEach { if (it.isFile && now - it.lastModified() > TIMED_KEPT_MS) it.delete() }
    }

    /** Hashed, because the id of a local file is not a safe file name. */
    private fun fileFor(songId: String): File? {
        val folder = dir ?: return null
        val hash = MessageDigest.getInstance("SHA-256").digest(songId.toByteArray())
        return File(folder, hash.joinToString("") { "%02x".format(it) } + ".json")
    }
}
