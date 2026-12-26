package com.lyrenne.desktop.playback

import com.lyrenne.desktop.AppPaths
import com.lyrenne.desktop.auth.AuthCredentials
import com.lyrenne.desktop.download.DownloadManager
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertube.YouTube
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Live network, signed out: innertubex finds plain URLs that open the way VLC opens them. */
class StreamExtractionSmokeTest {
    private fun signedOut(block: suspend () -> Unit) = runBlocking {
        val cookie = YouTube.cookie
        YouTube.cookie = null
        try { block() } finally { YouTube.cookie = cookie; StreamExtraction.enabled = true }
    }

    @Test
    fun findsAPlainUrlForSeveralSongs() = signedOut {
        for (id in listOf("dQw4w9WgXcQ", "BeyEGebJ1l4", "fJ9rUzIMcZQ")) {
            val started = System.currentTimeMillis()
            val found = StreamExtraction.find(id, AudioQuality.HIGH)
            println("$id: ${found?.profile} ${found?.mimeType} ${found?.bitrate?.div(1000)} kbps, ${found?.contentLength} bytes, ${System.currentTimeMillis() - started} ms")
            assertNotNull("innertubex found nothing for $id", found)
            assertTrue("no length, so a download could not resume", found!!.contentLength > 0)
        }
    }

    @Test
    fun aRefusedClientIsSkipped() = signedOut {
        val first = StreamExtraction.find("dQw4w9WgXcQ", AudioQuality.HIGH)!!
        val second = StreamExtraction.find("dQw4w9WgXcQ", AudioQuality.HIGH, skip = setOf(first.profile))
        println("skipped ${first.profile}, got ${second?.profile}")
        assertTrue(second?.profile != first.profile)
    }

    @Test
    fun theOldChainStillStandsBehindIt() = signedOut {
        StreamExtraction.enabled = false
        val info = DownloadManager.getStreamInfo("dQw4w9WgXcQ")
        assertTrue(DownloadManager.streamStatus(info!!.baseUrl) in 200..299)
    }

    /** Issue #37: the next song's stream is found while this one plays, and the last one's is kept. */
    @Test
    fun nextAndPreviousDoNotWaitForYouTube() = signedOut {
        val player = DesktopPlayer()
        try {
            player.downloadedFileFor = { null }
            player.autoplayAllowed = { false }
            val songs = listOf("dQw4w9WgXcQ", "BeyEGebJ1l4", "fJ9rUzIMcZQ").map { SongInfo(it, it, "Artist", null) }
            suspend fun took(block: suspend () -> Unit): Long {
                val from = System.nanoTime(); block(); return (System.nanoTime() - from) / 1_000_000
            }
            val first = took { assertTrue(player.playQueue(songs)) }
            kotlinx.coroutines.delay(5_000)
            val next = took { player.playNext() }
            val previous = took { player.playPrevious() }
            println("first start $first ms, next $next ms, previous $previous ms")
            assertEquals(songs[0].id, player.state.value.currentSong?.id)
            assertTrue("next took $next ms, previous $previous ms", next < 100 && previous < 100)
        } finally {
            player.release()
        }
    }

    @Test
    fun qualityFollowsTheSettingAndLinuxGetsOpus() {
        assertEquals(AudioQuality.MP4, StreamExtraction.qualityFor(128, linux = false))
        assertEquals(AudioQuality.HIGH, StreamExtraction.qualityFor(256, linux = false))
        assertEquals(AudioQuality.AUTO, StreamExtraction.qualityFor(128, linux = true))
    }

    /** -PliveAccount: looks streams up with the dev credentials.json. Reads only, plays and reports nothing. */
    @Test
    fun findsStreamsSignedIn() = runBlocking {
        assumeTrue(System.getProperty("liveAccount") != null)
        assumeTrue("no dev credentials.json", AppPaths.credentialsFile.exists())
        val saved = listOf(YouTube.cookie, YouTube.visitorData, YouTube.dataSyncId, YouTube.authUser)
        try {
            val c = Json { ignoreUnknownKeys = true }.decodeFromString<AuthCredentials>(AppPaths.credentialsFile.readText())
            YouTube.cookie = c.cookie
            YouTube.visitorData = c.visitorData.takeIf { it.isNotBlank() }
            YouTube.authUser = c.accountIndex.toString()
            YouTube.dataSyncId = c.dataSyncId.substringBefore("||").takeIf { it.isNotBlank() }
            assertTrue("the saved sign-in has expired", YouTube.accountInfo().isSuccess)
            for (id in listOf("dQw4w9WgXcQ", "BeyEGebJ1l4", "fJ9rUzIMcZQ")) for (quality in listOf(AudioQuality.HIGH, AudioQuality.MP4)) {
                val started = System.currentTimeMillis()
                val found = StreamExtraction.find(id, quality)
                println("$id $quality: signedIn=${found?.signedIn} ${found?.profile} ${found?.mimeType} ${found?.bitrate?.div(1000)} kbps, ${System.currentTimeMillis() - started} ms")
                assertNotNull("nothing for $id", found)
                assertTrue("only worked signed out for $id", found!!.signedIn)
            }
            // The clients that carry the account, not only the ones that ignore it
            val skip = mutableSetOf<String>()
            repeat(8) {
                val f = StreamExtraction.find("dQw4w9WgXcQ", AudioQuality.HIGH, skip) ?: return@repeat
                println("without ${skip.size}: signedIn=${f.signedIn} ${f.profile}")
                skip += f.profile
            }
        } finally {
            YouTube.cookie = saved[0]; YouTube.visitorData = saved[1]; YouTube.dataSyncId = saved[2]; YouTube.authUser = saved[3] ?: "0"
        }
    }
}
