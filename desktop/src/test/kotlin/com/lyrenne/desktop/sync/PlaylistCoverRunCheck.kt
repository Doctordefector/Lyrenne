package com.lyrenne.desktop.sync

import com.lyrenne.desktop.AppPaths
import com.lyrenne.desktop.art.CoverCrop
import com.lyrenne.desktop.art.CoverPicture
import com.lyrenne.desktop.auth.AuthCredentials
import com.lyrenne.desktop.backup.BackupManager
import com.lyrenne.desktop.db.DatabaseHelper
import com.metrolist.innertube.YouTube
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

/**
 * Dev tools, off unless asked for.
 *
 *   ./gradlew :desktop:test --tests '*PlaylistCoverRunCheck*' -Psnapshots           local covers, dev database
 *   ./gradlew :desktop:test --tests '*PlaylistCoverRunCheck*' -PliveAccount=write   WRITES to the account in the
 *       dev credentials.json: makes a playlist, gives it a cover, takes the cover off, deletes the playlist
 */
class PlaylistCoverRunCheck {
    private fun jpeg() = CoverPicture.encode(CoverPicture.decode(File("src/main/resources/icon.png").readBytes()), CoverCrop())

    @Test
    fun aLocalCoverIsSavedBackedUpAndCleanedUp(): Unit = runBlocking {
        assumeTrue(System.getProperty("snapshots") != null)
        DatabaseHelper.initialize()
        val id = DatabaseHelper.createLocalPlaylist("Cover check")
        suspend fun row() = DatabaseHelper.getPlaylistById(id).first()!!
        suspend fun settled() = withTimeout(10_000) { PlaylistCovers.status.first { it[id]?.busy != true } }
        try {
            PlaylistCovers.set(row(), jpeg()); settled()
            assertNull(PlaylistCovers.status.value[id])
            val first = PlaylistCovers.art(row().thumbnailUrl) as File
            assertTrue(first.exists())

            val zip = File.createTempFile("cover-check", ".zip")
            BackupManager.exportBackup(zip).getOrThrow()
            ZipFile(zip).use { assertTrue(it.getEntry("playlist-covers/${first.name}") != null) }
            zip.delete()

            PlaylistCovers.set(row(), jpeg()); settled()
            val second = PlaylistCovers.art(row().thumbnailUrl) as File
            assertTrue(second.exists() && second != first)
            assertFalse("the replaced picture was left behind", first.exists())

            PlaylistCovers.remove(row()); settled()
            assertNull(row().thumbnailUrl)
            assertFalse(second.exists())
        } finally {
            DatabaseHelper.deletePlaylist(id)
        }
    }

    @Test
    fun aCoverReachesYouTubeAndComesOff(): Unit = runBlocking {
        assumeTrue(System.getProperty("liveAccount") == "write")
        assumeTrue("no dev credentials.json", AppPaths.credentialsFile.exists())
        val c = Json { ignoreUnknownKeys = true }.decodeFromString<AuthCredentials>(AppPaths.credentialsFile.readText())
        YouTube.cookie = c.cookie
        YouTube.visitorData = c.visitorData.takeIf { it.isNotBlank() }
        YouTube.authUser = c.accountIndex.toString()
        YouTube.dataSyncId = c.dataSyncId.substringBefore("||").takeIf { it.isNotBlank() }

        val id = YouTubeEdits.live.createPlaylist("Lyrenne cover check").getOrThrow()
        try {
            val set = YouTube.uploadCustomThumbnailLink(id, jpeg())
            println("set: $set")
            set.getOrThrow()
            delay(3_000)
            val shown = YouTube.playlist(id).getOrThrow().playlist.thumbnail
            println("playlist now shows: $shown")
            assertTrue("not recognised as a chosen cover: $shown", PlaylistCovers.isCustom(shown))
            val removed = YouTube.removeThumbnailPlaylist(id)
            println("removed: $removed")
            removed.getOrThrow()
            delay(3_000)
            assertEquals(false, PlaylistCovers.isCustom(YouTube.playlist(id).getOrThrow().playlist.thumbnail))
        } finally {
            println("deleted: ${YouTubeEdits.live.deletePlaylist(id).isSuccess}")
        }
    }
}
