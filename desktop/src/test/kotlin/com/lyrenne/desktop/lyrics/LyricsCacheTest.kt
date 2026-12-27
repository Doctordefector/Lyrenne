package com.lyrenne.desktop.lyrics

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LyricsCacheTest {
    private val day = 24 * 60 * 60 * 1000L
    private val before = LyricsCache.dir
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("lyrics-cache").toFile()
        LyricsCache.dir = dir
    }

    @After
    fun tearDown() {
        LyricsCache.dir = before
        dir.deleteRecursively()
    }

    @Test
    fun `lyrics come back, for a local file's path too, until removed`() {
        val id = """local:C:\Music\a?b.mp3"""
        val timed = LyricsCandidate("LrcLib", "[00:01.00]hi")
        LyricsCache.put(id, timed)
        assertEquals(timed, LyricsCache.get(id))
        assertNull(LyricsCache.get("other"))
        LyricsCache.remove(id)
        assertNull(LyricsCache.get(id))
    }

    @Test
    fun `plain lyrics expire long before timed ones`() {
        LyricsCache.put("timed", LyricsCandidate("LrcLib", "[00:01.00]hi"))
        LyricsCache.put("plain", LyricsCandidate("LrcLib", "hi"))
        val now = System.currentTimeMillis()
        assertNotNull(LyricsCache.get("plain", now + 6 * day))
        assertNull(LyricsCache.get("plain", now + 8 * day))
        assertNotNull(LyricsCache.get("timed", now + 80 * day))
        assertNull(LyricsCache.get("timed", now + 91 * day))
        LyricsCache.prune(now + 91 * day)
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test
    fun `a damaged file is looked up again`() {
        LyricsCache.put("song", LyricsCandidate("LrcLib", "hi"))
        dir.listFiles()!!.single().writeText("{not json")
        assertNull(LyricsCache.get("song"))
    }
}
