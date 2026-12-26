package com.lyrenne.desktop.movein

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class PatientSearchTest {
    private class Refused : Exception()
    private val hit = listOf(Candidate("v", "Song", listOf("Artist"), durationSec = 200))
    private val waits = ArrayList<Long>()

    private fun patient(search: suspend (String, Boolean) -> List<Candidate>) =
        PatientSearch(search, isRefusal = { it is Refused }, wait = { waits += it; yield() })

    @Test
    fun `workers refused together share one pause and then all succeed`() = runBlocking {
        var calls = 0
        val s = patient { _, _ -> val n = ++calls; yield(); if (n <= 3) throw Refused(); hit }
        val found = (1..3).map { async { s.find("q$it", false) } }.awaitAll()
        assertTrue(found.all { it == hit })
        assertEquals(listOf(15_000L), waits)
        assertEquals(6, calls)
    }

    @Test
    fun `a lasting block stops the requests instead of piling them up`() = runBlocking {
        var calls = 0
        val s = patient { _, _ -> calls++; throw Refused() }
        repeat(50) { assertTrue(runCatching { s.find("q$it", false) }.exceptionOrNull() is PatientSearch.RefusedException) }
        assertTrue(s.refused)
        assertEquals(PatientSearch.PAUSES_MS, waits)
        assertEquals(3, calls)
    }

    @Test
    fun `a dropped connection is retried, a song that is not there is not`() = runBlocking {
        var calls = 0
        assertEquals(hit, patient { _, _ -> if (++calls < 3) throw IOException() else hit }.find("q", false))
        assertEquals(3, calls)
        calls = 0
        assertEquals(emptyList<Candidate>(), patient { _, _ -> calls++; emptyList() }.find("q", false))
        assertEquals(1, calls)
    }

    @Test
    fun `a failed video search keeps a usable song but never claims not found`() = runBlocking {
        val source = SourceTrack("Song", listOf("Artist"), null, 200_000)
        val usable = Candidate("u", "Song", listOf("Artist"), durationSec = 400, album = "Live at Home")
        val m = TrackMatcher.match(source) { _, videos -> if (videos) throw IOException() else listOf(usable) }
        assertEquals("u", m.chosen?.videoId)
        assertTrue(runCatching { TrackMatcher.match(source) { _, videos -> if (videos) throw IOException() else emptyList() } }.isFailure)
    }
}
