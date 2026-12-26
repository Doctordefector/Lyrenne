package com.lyrenne.desktop.sync

import com.lyrenne.desktop.AppPaths
import com.lyrenne.desktop.art.CoverCrop
import com.lyrenne.desktop.art.CoverPicture
import com.lyrenne.desktop.auth.AuthManager
import com.lyrenne.desktop.db.DatabaseHelper
import com.lyrenne.desktop.download.DownloadManager
import com.lyrenne.desktop.download.DownloadStatus
import com.lyrenne.desktop.playback.SongInfo
import com.lyrenne.desktop.settings.PreferencesManager
import com.metrolist.innertube.YouTube
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Dev tool, off unless asked for: the app's own sync, playlists and downloads against YouTube, with
 * the dev database and credentials.json. WRITES to the account: throwaway playlists, deleted after.
 * LYRENNE_FFMPEG=<path> also decodes every download from end to end.
 *
 *   ./gradlew :desktop:test --tests '*LibraryLiveCheck*' -PliveAccount=write
 */
class LibraryLiveCheck {
    private val songs = listOf(
        SongInfo("dQw4w9WgXcQ", "Never Gonna Give You Up", "Rick Astley", null, duration = 213),
        SongInfo("fJ9rUzIMcZQ", "Bohemian Rhapsody", "Queen", null, duration = 360),
    )

    companion object { private var ready = false }

    @Before
    fun signIn() {
        assumeTrue(System.getProperty("liveAccount") == "write")
        assumeTrue("no dev credentials.json", AppPaths.credentialsFile.exists())
        if (!ready) {
            DatabaseHelper.initialize()
            PreferencesManager.initialize()
            // The backup before a first sync would put the sign-in in a ZIP beside the build
            PreferencesManager.setSyncPruneBackupDone(true)
            // Not initialize(): that rotates the session's cookies
            AuthManager.loadFromDisk()
            ready = true
        }
        assertTrue("not signed in", AuthManager.authState.value.isLoggedIn)
        songs.forEach { DatabaseHelper.insertSong(id = it.id, title = it.title, duration = it.duration, thumbnailUrl = null, albumName = null) }
    }

    private suspend fun sync(full: Boolean): SyncState {
        val started = System.currentTimeMillis()
        withTimeout(180_000) { LibrarySync.syncState.first { !it.isSyncing } }
        LibrarySync.syncLibrary(full)
        // It starts on another thread, so "not syncing" straight away would be the sync before
        withTimeout(10_000) { LibrarySync.syncState.first { it.isSyncing } }
        return withTimeout(180_000) { LibrarySync.syncState.first { !it.isSyncing } }
            .also { println("sync(full=$full): ${it.progress} error=${it.error} in ${System.currentTimeMillis() - started} ms") }
    }

    private suspend fun <T> eventually(what: String, want: T, read: suspend () -> T) {
        var got = read()
        repeat(10) { if (got == want) return@repeat; delay(2_000); got = read() }
        println("$what: $got")
        assertEquals(what, want, got)
    }

    private fun row(id: String) = DatabaseHelper.getAllPlaylistsOnce().firstOrNull { it.id == id }
    private suspend fun remoteSongs(id: String) = YouTube.playlist(id).getOrThrow().songs.map { it.id }
    /** Waits for it: the removal runs on its own, and a failed test would end the process first. */
    private suspend fun discard(id: String) {
        row(id)?.let(YouTubeWrites::removePlaylist)
        repeat(20) { if (row(id) != null) delay(500) }
        println("removed $id: ${row(id) == null}")
    }

    private fun jpeg() = CoverPicture.encode(CoverPicture.decode(File("src/main/resources/icon.png").readBytes()), CoverCrop())

    @Test
    fun theLibrarySyncs(): Unit = runBlocking {
        val state = sync(full = true)
        assertNull(state.error)
        val liked = DatabaseHelper.getLikedSongsOnce().size
        val said = Regex("Synced (\\d+) songs").find(state.progress)!!.groupValues[1].toInt()
        println("liked here: $liked, YouTube says $said; playlists ${DatabaseHelper.getAllPlaylistsOnce().size}, albums ${DatabaseHelper.getAllAlbumsOnce().size}, artists ${DatabaseHelper.getAllArtistsOnce().size}")
        assertTrue("nothing came in", liked > 0 && DatabaseHelper.getAllPlaylistsOnce().isNotEmpty())
        // Again, the quick way every launch does it: nothing may go missing
        assertNull(sync(full = false).error)
        assertEquals(liked, DatabaseHelper.getLikedSongsOnce().size)
    }

    @Test
    fun aPlaylistGoesBothWays(): Unit = runBlocking {
        val id = YouTubeWrites.createPlaylist("Lyrenne sync check")
        try {
            assertTrue("it stayed local: ${YouTubeWrites.lastError.value}", YouTubeWrites.isRemote(id))
            // Out: what the app's buttons do
            songs.forEachIndexed { i, s -> DatabaseHelper.addSongToPlaylist(id, s.id, i); YouTubeWrites.addToPlaylist(id, s.id); delay(1_500) }
            eventually("songs on YouTube", songs.map { it.id }.toSet()) { remoteSongs(id).toSet() }
            YouTubeWrites.removeFromPlaylist(id, songs[0].id)
            eventually("after removing one", listOf(songs[1].id)) { remoteSongs(id) }
            YouTubeWrites.renamePlaylist(id, "Lyrenne sync check 2")
            eventually("name on YouTube", "Lyrenne sync check 2") { YouTube.playlist(id).getOrThrow().playlist.title }
            PlaylistCovers.set(row(id)!!, jpeg())
            withTimeout(60_000) { PlaylistCovers.status.first { it[id]?.busy != true } }
            assertNull(PlaylistCovers.status.value[id]?.error)
            // In: the new name and cover arrive with a sync
            eventually("name after a sync", "Lyrenne sync check 2") { sync(full = false); row(id)?.name }
            println("cover here is custom: ${PlaylistCovers.isCustom(row(id)?.thumbnailUrl)}")
            assertTrue(PlaylistCovers.isCustom(row(id)?.thumbnailUrl))
            assertNull(YouTubeWrites.lastError.value)
        } finally {
            discard(id)
        }
        eventually("gone here", true) { row(id) == null }
        eventually("gone on YouTube", false) { YouTube.library("FEmusic_liked_playlists").getOrThrow().items.any { it.id == id } }
    }

    @Test
    fun aLyrenneOnlyPlaylistIsPutOnYouTube(): Unit = runBlocking {
        val local = DatabaseHelper.createLocalPlaylist("Lyrenne push check")
        songs.forEachIndexed { i, s -> DatabaseHelper.addSongToPlaylist(local, s.id, i) }
        PlaylistCovers.set(row(local)!!, jpeg())
        withTimeout(10_000) { PlaylistCovers.status.first { it[local]?.busy != true } }
        val result = YouTubeWrites.pushLocalPlaylist(local).getOrThrow()
        try {
            println("pushed: total=${result.total} refused=${result.refused}")
            assertEquals(0, result.refused)
            eventually("songs on YouTube, in order", songs.map { it.id }) { remoteSongs(result.remoteId) }
            assertNull("the local copy is still here", row(local))
            println("its cover came along: ${PlaylistCovers.isCustom(row(result.remoteId)?.thumbnailUrl)}")
            assertTrue(PlaylistCovers.isCustom(row(result.remoteId)?.thumbnailUrl))
        } finally {
            discard(result.remoteId)
        }
        eventually("gone here", true) { row(result.remoteId) == null }
        eventually("gone on YouTube", false) { YouTube.library("FEmusic_liked_playlists").getOrThrow().items.any { it.id == result.remoteId } }
    }

    private suspend fun download(list: List<SongInfo>, folder: String?) {
        DownloadManager.queueDownloads(list, folder)
        delay(500)
        withTimeout(150_000) {
            DownloadManager.activeDownloads.first { active ->
                active.values.firstOrNull { it.status == DownloadStatus.ERROR }?.let { error("${it.songTitle}: ${it.error}") }
                list.all { DownloadManager.isDownloaded(it.id) } && active.isEmpty()
            }
        }
    }

    private fun decodes(file: File) {
        val ffmpeg = System.getenv("LYRENNE_FFMPEG") ?: return println("not decoded, no LYRENNE_FFMPEG")
        val p = ProcessBuilder(ffmpeg, "-hide_banner", "-v", "error", "-xerror", "-i", file.path, "-f", "null", "-").redirectErrorStream(true).start()
        val said = p.inputStream.bufferedReader().readText()
        assertEquals("does not decode: $said", 0, p.waitFor())
        assertEquals("", said.trim())
    }

    @Test
    fun songsDownloadResumeAndDelete(): Unit = runBlocking {
        songs.forEach { DownloadManager.deleteDownload(it.id) }
        val started = System.currentTimeMillis()
        download(songs, "Lyrenne download check")
        val files = songs.map { checkNotNull(DownloadManager.getDownloadPathById(it.id)) }
        println("downloaded in ${System.currentTimeMillis() - started} ms: " + files.joinToString { "${it.parentFile.name}/${it.name} ${it.length()}" })
        files.forEach { assertEquals("Lyrenne download check", it.parentFile.name); decodes(it) }

        // Resume: half of it on disk, as a closed lid leaves it, must end as the very same file
        val song = songs[0]
        val whole = files[0].readBytes()
        DownloadManager.deleteDownload(song.id)
        eventually("deleted", false) { DownloadManager.isDownloaded(song.id) }
        val dir = files[0].parentFile.apply { mkdirs() }
        DownloadManager.partFile(dir, song.id, whole.size.toLong()).writeBytes(whole.copyOf(whole.size / 2))
        download(listOf(song), "Lyrenne download check")
        val resumed = checkNotNull(DownloadManager.getDownloadPathById(song.id))
        assertArrayEquals("the resumed file differs", whole, resumed.readBytes())
        println("resumed from half: identical, ${resumed.length()} bytes")

        songs.forEach { DownloadManager.deleteDownload(it.id) }
        eventually("all deleted", false) { songs.any { DownloadManager.isDownloaded(it.id) } }
        eventually("folder cleaned up", false) { dir.exists() }
        assertNotNull(dir)
        assertFalse(files.any { it.exists() })
    }

    /** Named to run by itself after a run that died: removes only playlists these checks made. */
    @Test
    fun zLeftoversAreRemoved(): Unit = runBlocking {
        val ours = Regex("Lyrenne (sync|push|edit|cover) check( 2)?")
        suspend fun left() = YouTube.library("FEmusic_liked_playlists").getOrThrow().items.filter { ours.matches(it.title) }
        val found = left()
        println("leftovers: ${found.map { it.title }}")
        found.forEach { YouTubeEdits.live.deletePlaylist(it.id).getOrThrow() }
        eventually("leftovers now", 0) { left().size }
    }
}
