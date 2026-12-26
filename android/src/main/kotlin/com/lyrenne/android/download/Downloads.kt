package com.lyrenne.android.download

import android.content.Context
import com.lyrenne.android.playback.StreamResolver
import com.lyrenne.android.playback.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Songs saved for offline play. Files live in app-specific storage
 * (`Android/data/com.lyrenne.android/files/Downloads`, or internal storage when there is no
 * external volume): no storage permission, nothing in the user's own folders, removed with the
 * app. The player prefers a downloaded file over the network wherever the song is queued
 * ([fileFor], the desktop's `mediaFor` rule).
 *
 * The queue is state on disk, not a list in memory: `downloads.json` holds both what finished and
 * what is waiting, so a reboot or a killed app resumes the queue, and a partial file resumes at
 * its last byte (see [DownloadRules.partialName]). Two songs at a time, three attempts each, then
 * the song parks as failed with a Retry button.
 */
object Downloads {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private lateinit var appContext: Context
    private lateinit var dir: File
    private lateinit var store: File
    private val http = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()

    private val _done = MutableStateFlow<Map<String, DownloadedSong>>(emptyMap())
    /** Downloaded songs by id, newest first. */
    val done: StateFlow<Map<String, DownloadedSong>> = _done.asStateFlow()

    private val _active = MutableStateFlow<Map<String, ActiveDownload>>(emptyMap())
    /** Waiting, running and failed downloads by id, in queue order. */
    val active: StateFlow<Map<String, ActiveDownload>> = _active.asStateFlow()

    private val jobs = HashMap<String, Job>()

    const val EXPIRED = "Your YouTube sign-in expired. Sign in again in Settings"

    fun init(context: Context) {
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
        dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "Downloads").apply { mkdirs() }
        store = File(context.filesDir, "downloads.json")
        val saved = runCatching { DownloadRules.json.decodeFromString<DownloadsFile>(store.readText()) }.getOrNull() ?: DownloadsFile()
        // A file deleted behind our back (cleared storage, a file manager) is simply not downloaded
        _done.value = saved.done.filter { File(it.path).exists() }.sortedByDescending { it.addedAt }.associateBy { it.track.id }
        _active.value = saved.queue.associate { it.id to ActiveDownload(it.toTrack(), DownloadStatus.Waiting) } +
            saved.failed.associate { it.id to ActiveDownload(it.toTrack(), DownloadStatus.Failed("Did not download")) }
    }

    /** Ids still on their way (waiting or running), without the ones that failed. */
    fun working(active: Map<String, ActiveDownload>): Set<String> = active.filterValues { it.status !is DownloadStatus.Failed }.keys
    fun failed(active: Map<String, ActiveDownload>): Set<String> = active.filterValues { it.status is DownloadStatus.Failed }.keys

    /** Tries [ids] again. */
    fun retry(ids: Collection<String>) {
        synchronized(lock) {
            _active.value = _active.value.mapValues { (id, a) -> if (id in ids && a.status is DownloadStatus.Failed) a.copy(status = DownloadStatus.Waiting) else a }
            save()
        }
        pump()
    }

    /** The downloaded file for [id], or null. Safe from any thread (the player's loader asks). */
    fun fileFor(id: String): File? {
        if (!::appContext.isInitialized) return null
        return _done.value[id]?.let { File(it.path) }?.takeIf { it.exists() }
    }

    /** Queues [tracks] that are not downloaded or queued yet, and starts working. */
    fun enqueue(tracks: List<Track>) {
        synchronized(lock) {
            val add = DownloadRules.toQueue(tracks, _done.value.keys, _active.value.keys)
            if (add.isEmpty()) return
            _active.value = _active.value + add.associate { it.id to ActiveDownload(it, DownloadStatus.Waiting) }
            save()
        }
        pump()
    }

    /** Starts whatever was left waiting from an earlier run. Called when the app opens. */
    fun resume() = pump()

    fun cancel(id: String) {
        synchronized(lock) {
            jobs.remove(id)?.cancel()
            _active.value = _active.value - id
            save()
        }
        dir.listFiles { f -> f.name.startsWith("$id-") && f.name.endsWith(".part") }?.forEach { it.delete() }
        pump()
    }

    /** Stops several at once: one save, one sweep. */
    fun cancel(ids: Collection<String>) {
        val set = ids.toSet()
        synchronized(lock) {
            set.forEach { jobs.remove(it)?.cancel() }
            _active.value = _active.value - set
            save()
        }
        dir.listFiles { f -> f.name.endsWith(".part") && f.name.substringBeforeLast('-') in set }?.forEach { it.delete() }
        pump()
    }

    fun cancelAll() = cancel(_active.value.keys.toList())

    fun retry(id: String) {
        synchronized(lock) {
            val a = _active.value[id] ?: return
            _active.value = _active.value + (id to a.copy(status = DownloadStatus.Waiting))
        }
        pump()
    }

    fun retryFailed() {
        synchronized(lock) {
            _active.value = _active.value.mapValues { (_, a) -> if (a.status is DownloadStatus.Failed) a.copy(status = DownloadStatus.Waiting) else a }
        }
        pump()
    }

    /** Deletes a downloaded song's file. */
    fun delete(id: String) {
        val song = synchronized(lock) {
            val s = _done.value[id] ?: return
            _done.value = _done.value - id
            save()
            s
        }
        File(song.path).delete()
    }

    /** Deletes several downloaded songs: one save. */
    fun delete(ids: Collection<String>) {
        val gone = synchronized(lock) {
            val g = ids.mapNotNull { _done.value[it] }
            _done.value = _done.value - ids.toSet()
            save()
            g
        }
        gone.forEach { File(it.path).delete() }
    }

    fun deleteAll() = delete(_done.value.keys.toList())

    fun bytesUsed(): Long = _done.value.values.sumOf { it.bytes }

    /** Starts downloads until [DownloadRules.PARALLEL] are running or nothing is waiting. */
    private fun pump() {
        if (!::appContext.isInitialized) return
        val start = synchronized(lock) {
            val running = jobs.size
            val waiting = _active.value.values.filter { it.status == DownloadStatus.Waiting && it.track.id !in jobs }
            waiting.take((DownloadRules.PARALLEL - running).coerceAtLeast(0)).onEach { a ->
                _active.value = _active.value + (a.track.id to a.copy(status = DownloadStatus.Running(-1f)))
            }
        }
        start.forEach { a ->
            // Registered before it starts, or a song that finished at once would remove itself
            // before the assignment put it back (the desktop's LAZY rule)
            val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) { run(a.track) }
            synchronized(lock) { jobs[a.track.id] = job }
            job.start()
        }
        if (_active.value.isNotEmpty()) DownloadService.ensureRunning(appContext)
    }

    private suspend fun run(track: Track) {
        var lastError = "Could not download"
        try {
            // The first try, then one retry after each delay
            for ((attempt, wait) in (listOf(0L) + DownloadRules.retryDelaysMs).withIndex()) {
                if (wait > 0) delay(wait)
                try {
                    val file = fetch(track)
                    finish(track, file)
                    return
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e.message ?: lastError
                    Timber.w("Download ${track.id}: attempt ${attempt + 1} failed: $lastError")
                    // A 403 is usually the sign-in gone stale: check it (rotating the cookies)
                    // before the next attempt, and stop trying once YouTube says it expired
                    if (lastError == "HTTP 403") com.lyrenne.android.auth.Session.refresh()
                    if (com.lyrenne.android.auth.Session.expired.value) { lastError = EXPIRED; break }
                }
            }
            update(track.id) { it.copy(status = DownloadStatus.Failed(lastError)) }
            synchronized(lock) { save() }
        } finally {
            synchronized(lock) { jobs.remove(track.id) }
            pump()
        }
    }

    /**
     * One attempt: resolve a fresh URL (an expired one and a dropped connection look the same), then
     * fetch it in ranged chunks into the partial file, resuming from whatever is already there.
     */
    private suspend fun fetch(track: Track): File {
        val stream = StreamResolver.resolve(track.id) ?: throw IOException(
            if (com.metrolist.innertube.YouTube.cookie == null) "YouTube refused this song signed out" else "No playable stream"
        )
        val total = stream.contentLength ?: throw IOException("The stream did not say how big it is")
        val part = File(dir, DownloadRules.partialName(track.id, total))
        // Stale partials from another encoding of the same song can never be resumed; sweep them
        dir.listFiles { f -> f.name.startsWith("${track.id}-") && f.name.endsWith(".part") && f != part }?.forEach { it.delete() }
        var offset = if (part.exists()) part.length().coerceAtMost(total) else 0L
        var lastReport = 0L
        FileOutputStream(part, true).use { out ->
            while (offset < total) {
                kotlin.coroutines.coroutineContext.ensureActive()
                val range = DownloadRules.nextChunk(offset, total)
                val request = Request.Builder().url(DownloadRules.rangedUrl(stream.url, range.first, range.last))
                    .apply { stream.headers.forEach { (k, v) -> header(k, v) } }.build()
                http.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                    val body = response.body ?: throw IOException("Empty response")
                    body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            kotlin.coroutines.coroutineContext.ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            offset += n
                            val now = System.currentTimeMillis()
                            if (now - lastReport > 250) {
                                lastReport = now
                                update(track.id) { it.copy(status = DownloadStatus.Running(offset.toFloat() / total)) }
                            }
                        }
                    }
                }
                // On disk before the next chunk's offset trusts it
                out.fd.sync()
            }
        }
        val target = File(dir, "${track.id}.${DownloadRules.extension(stream.mimeType)}")
        target.delete()
        if (!part.renameTo(target)) throw IOException("Could not save the file")
        return target
    }

    private fun finish(track: Track, file: File): Unit = synchronized(lock) {
        if (track.id !in _active.value) { file.delete(); return }   // cancelled while it finished
        val song = DownloadedSong(SavedTrack.of(track), file.absolutePath, file.length(), System.currentTimeMillis())
        _done.value = mapOf(track.id to song) + _done.value
        _active.value = _active.value - track.id
        save()
        Timber.i("Download ${track.id}: saved ${file.length()} bytes")
    }

    /** Changes a queued song's status, only while it is still queued (a cancel wins). */
    private fun update(id: String, change: (ActiveDownload) -> ActiveDownload): Unit = synchronized(lock) {
        val a = _active.value[id] ?: return
        _active.value = _active.value + (id to change(a))
    }

    private fun save() {
        val file = DownloadsFile(
            done = _done.value.values.toList(),
            queue = _active.value.values.filter { it.status !is DownloadStatus.Failed }.map { SavedTrack.of(it.track) },
            failed = _active.value.values.filter { it.status is DownloadStatus.Failed }.map { SavedTrack.of(it.track) },
        )
        runCatching {
            val tmp = File(store.parentFile, "downloads.json.tmp")
            tmp.writeText(DownloadRules.json.encodeToString(DownloadsFile.serializer(), file))
            if (!tmp.renameTo(store)) { store.delete(); tmp.renameTo(store) }
        }.onFailure { Timber.w("Downloads: could not save: ${it.message}") }
    }
}
