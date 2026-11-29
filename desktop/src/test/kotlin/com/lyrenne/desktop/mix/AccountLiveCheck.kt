package com.lyrenne.desktop.mix

import com.lyrenne.desktop.AppPaths
import com.lyrenne.desktop.auth.AuthCredentials
import com.lyrenne.desktop.sync.PlayReporter
import com.metrolist.innertube.YouTube
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Dev tool, not a check: runs Mix and play reporting against YouTube for real, with the
 * credentials.json in the dev data folder when there is one. Off unless asked for:
 *
 *   ./gradlew :desktop:test --tests '*AccountLiveCheck*' -PliveAccount          builds mixes, reads only
 *   ./gradlew :desktop:test --tests '*AccountLiveCheck*' -PliveAccount=write    also reports one play
 *
 * The second WRITES to the account. The play it reports is of a song already in that account's
 * recent history, so the account's taste is not bent by a test.
 */
class AccountLiveCheck {
    private fun signIn() {
        val c = Json { ignoreUnknownKeys = true }.decodeFromString<AuthCredentials>(AppPaths.credentialsFile.readText())
        YouTube.cookie = c.cookie
        YouTube.visitorData = c.visitorData.takeIf { it.isNotBlank() }
        YouTube.authUser = c.accountIndex.toString()
        YouTube.dataSyncId = c.dataSyncId.takeIf { it.isNotBlank() }?.let { raw ->
            raw.takeIf { !it.contains("||") }
                ?: raw.takeIf { it.endsWith("||") }?.substringBefore("||")
                ?: raw.substringAfter("||")
        }
    }

    /** Reads only: the dev library, and YouTube's radios for a few of its songs. */
    @Test
    fun aMixBuildsFromTheDevLibrary(): Unit = runBlocking {
        assumeTrue(System.getProperty("liveAccount") != null)
        if (AppPaths.credentialsFile.exists()) signIn()
        com.lyrenne.desktop.db.DatabaseHelper.initialize()
        com.lyrenne.desktop.settings.PreferencesManager.initialize()
        for (blend in listOf(MixBlend.BALANCED, MixBlend.DISCOVER)) {
            val started = System.currentTimeMillis()
            val outcome = MixMaker.make(blend)
            val mix = (outcome as? MixMaker.Outcome.Ready)?.mix
            println("mix ${blend.name}: $outcome".take(60) + " -> ${mix?.songs?.size} songs, ${mix?.newCount} new, ${System.currentTimeMillis() - started} ms")
            assertTrue("no mix: $outcome", mix != null && mix.songs.size == MIX_SIZE)
            assertEquals(Math.round(MIX_SIZE * blend.newShare), mix!!.newCount)
            assertEquals(MIX_SIZE, mix.songs.map { it.id }.toSet().size)
        }
    }

    @Test
    fun historyReadsAndAReportedPlayLands(): Unit = runBlocking {
        assumeTrue(System.getProperty("liveAccount") != null)
        assumeTrue("no dev credentials.json", AppPaths.credentialsFile.exists())
        // Writes to the account, so it wants its own flag on top
        assumeTrue(System.getProperty("liveAccount") == "write")
        signIn()

        val before = MixMaker.remoteHistory()
        println("history: ${before.size} plays, ${before.map { it.id }.toSet().size} songs")
        assertTrue("YouTube history came back empty: signed out, or history is paused on the account", before.isNotEmpty())

        // Not the newest play, so landing first afterwards proves something
        val target = before.map { it.id }.distinct().let { it.getOrNull(4) ?: it.last() }
        val url = PlayReporter.trackingUrlFor(target)
        println("tracking url: ${url?.substringBefore('?')}")
        assertTrue("no playback tracking URL in the WEB_REMIX player response", url != null)

        assertTrue("YouTube refused the report", PlayReporter.send(url!!))
        var first: String? = null
        repeat(6) {
            delay(5_000)
            first = MixMaker.remoteHistory().firstOrNull()?.id
            if (first == target) return@repeat
        }
        println("history now opens with the reported song: ${first == target}")
        assertEquals("the reported play did not reach the top of the history", target, first)
    }
}
