package com.lyrenne.desktop.sync

import com.lyrenne.desktop.AppPaths
import com.lyrenne.desktop.auth.AuthCredentials
import com.lyrenne.desktop.playback.StreamExtraction
import com.metrolist.innertube.YouTube
import com.metrolist.innertubex.models.YouTubeClient
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64

/**
 * Dev tool, off unless asked for: WRITES to the account in the dev credentials.json, and puts back what it changes.
 *
 *   ./gradlew :desktop:test --tests '*YouTubeEditsLiveCheck*' -PliveAccount=write
 */
class YouTubeEditsLiveCheck {
    private val edits = YouTubeEdits.live

    @Before
    fun signIn() {
        assumeTrue(System.getProperty("liveAccount") == "write")
        assumeTrue("no dev credentials.json", AppPaths.credentialsFile.exists())
        val c = Json { ignoreUnknownKeys = true }.decodeFromString<AuthCredentials>(AppPaths.credentialsFile.readText())
        YouTube.cookie = c.cookie
        YouTube.visitorData = c.visitorData.takeIf { it.isNotBlank() }
        YouTube.authUser = c.accountIndex.toString()
        YouTube.dataSyncId = c.dataSyncId.substringBefore("||").takeIf { it.isNotBlank() }
    }

    private suspend fun <T> eventually(what: String, want: T, read: suspend () -> T) {
        var got = read()
        repeat(7) { if (got == want) return@repeat; delay(2_000); got = read() }
        println("$what: $got")
        assertEquals(what, want, got)
    }

    /** LIKE, DISLIKE or INDIFFERENT, as the watch page has it for this song. Null when it does not say. */
    private suspend fun likeStatus(id: String): String? {
        // Without this the library asks signed out, and every song then reads INDIFFERENT
        val tube = StreamExtraction.editor().also { it.useLoginForBrowse = true }
        val body = tube.next(YouTubeClient.WEB_REMIX, videoId = id, playlistId = null, playlistSetVideoId = null, index = null, params = null).bodyAsText()
        // {"key": <base64 with the song's id in it>, "likeStatus": ...}
        return Regex(""""likeStatusEntity"\s*:\s*\{\s*"key"\s*:\s*"([^"]+)"\s*,\s*"likeStatus"\s*:\s*"(\w+)"""").findAll(body)
            .firstOrNull { id in String(Base64.getUrlDecoder().decode(it.groupValues[1].replace("%3D", "")), Charsets.ISO_8859_1) }
            ?.groupValues?.get(2)
    }

    @Test
    fun aSongIsLikedAndUnliked(): Unit = runBlocking {
        // Prove the reading first: a song that is liked must read LIKE, or nothing gets touched
        val liked = YouTube.playlist("LM").getOrThrow().songs.first().id
        val known = likeStatus(liked)
        println("a liked song reads: $known")
        assertEquals("cannot read like status on this account", "LIKE", known)
        val id = listOf("BeyEGebJ1l4", "fJ9rUzIMcZQ", "dQw4w9WgXcQ").firstOrNull { likeStatus(it) == "INDIFFERENT" }
        assumeTrue("no candidate without a like or dislike", id != null)
        println("using $id")
        try {
            edits.likeVideo(id!!, true).getOrThrow()
            eventually("after like", "LIKE") { likeStatus(id) }
        } finally {
            delay(1_000)
            println("unlike: ${edits.likeVideo(id!!, false)}")
        }
        eventually("after unlike", "INDIFFERENT") { likeStatus(id) }
    }

    @Test
    fun aPlaylistIsMadeEditedAndDeleted(): Unit = runBlocking {
        val id = edits.createPlaylist("Lyrenne edit check").getOrThrow()
        suspend fun page() = YouTube.playlist(id).getOrThrow()
        try {
            val songs = listOf("dQw4w9WgXcQ", "fJ9rUzIMcZQ")
            songs.forEach { edits.addToPlaylist(id, it).getOrThrow(); delay(150) }
            eventually("songs after adding", songs) { page().songs.map { it.id } }
            val first = page().songs.first()
            edits.removeFromPlaylist(id, first.id, checkNotNull(first.setVideoId)).getOrThrow()
            eventually("songs after removing the first", songs.drop(1)) { page().songs.map { it.id } }
            edits.renamePlaylist(id, "Lyrenne edit check 2").getOrThrow()
            eventually("name after renaming", "Lyrenne edit check 2") { page().playlist.title }
        } finally {
            val deleted = edits.deletePlaylist(id)
            println("deleted: $deleted")
            assertTrue(deleted.isSuccess)
        }
        eventually("still in the library", false) {
            YouTube.library("FEmusic_liked_playlists").getOrThrow().items.any { it.id == id }
        }
    }
}
