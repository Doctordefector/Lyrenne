package com.lyrenne.desktop.playback

import com.lyrenne.desktop.download.DownloadManager
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertube.YouTube
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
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

    @Test
    fun qualityFollowsTheSettingAndLinuxGetsOpus() {
        assertEquals(AudioQuality.MP4, StreamExtraction.qualityFor(128, linux = false))
        assertEquals(AudioQuality.HIGH, StreamExtraction.qualityFor(256, linux = false))
        assertEquals(AudioQuality.AUTO, StreamExtraction.qualityFor(128, linux = true))
    }
}
