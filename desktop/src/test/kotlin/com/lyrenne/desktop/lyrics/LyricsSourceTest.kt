package com.lyrenne.desktop.lyrics

import com.lyrenne.desktop.lyrics.LyricsSource.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsSourceTest {
    private val plain = "Hello darkness my old friend\nI've come to talk with you again"
    private val lines = "[00:01.00]Hello darkness my old friend\n[00:05.00]I've come to talk with you again"
    private val words = "[00:01.00]Hello darkness\n<Hello:1.0:1.5|darkness:1.5:2.0>"
    private val otherSong = "[00:01.00]Never gonna give you up\n[00:05.00]Never gonna let you down"

    private val asked = mutableListOf<LyricsSource>()
    private val shown = mutableListOf<String>()

    private fun find(answers: Map<LyricsSource, String>, sources: List<LyricsSource> = LyricsSource.entries) =
        runBlocking {
            findBestLyrics(sources, { shown += it.source }) { source ->
                asked += source
                answers[source]?.let { LyricsCandidate(source.label, it) }
            }
        }

    @Test
    fun `plain lyrics show at once and give way to timed ones`() {
        assertEquals("KuGou", find(mapOf(LRCLIB to plain, KUGOU to lines, YOUTUBE to lines))?.source)
        assertEquals(listOf("LrcLib", "KuGou"), shown)
        // KuGou's are already as good as YouTube's can be
        assertEquals(listOf(BETTER_LYRICS, LRCLIB, KUGOU), asked)
    }

    @Test
    fun `word timing ends the lookup`() {
        assertEquals("BetterLyrics", find(mapOf(BETTER_LYRICS to words, LRCLIB to lines))?.source)
        assertEquals(listOf(BETTER_LYRICS), asked)
    }

    @Test
    fun `word timing wins whatever the order`() {
        val best = find(mapOf(BETTER_LYRICS to words, LRCLIB to lines), listOf(LRCLIB, BETTER_LYRICS))
        assertEquals("BetterLyrics", best?.source)
    }

    @Test
    fun `another song's timing does not replace the right words`() {
        assertEquals("LrcLib", find(mapOf(LRCLIB to plain, KUGOU to otherSong))?.source)
        assertTrue(YOUTUBE in asked)
    }

    @Test
    fun `plain lyrics are kept when nothing better exists`() {
        assertEquals("LrcLib", find(mapOf(LRCLIB to plain, YOUTUBE to plain))?.source)
        assertEquals(listOf("LrcLib"), shown)
    }

    @Test
    fun `only the given sources are asked`() {
        assertNull(find(mapOf(LRCLIB to lines), listOf(KUGOU, YOUTUBE)))
        assertEquals(listOf(KUGOU, YOUTUBE), asked)
    }

    @Test
    fun `lyrics are compared in scripts without spaces and with combining marks`() {
        fun same(a: String, b: String) = sameWords(LyricsCandidate("a", a), LyricsCandidate("b", b))
        assertTrue(same("夜に駆ける 沈むように", "[00:01.00]沈むように\n[00:03.00]夜に駆ける"))
        assertFalse(same("夜に駆ける", "[00:01.00]月亮代表我的心"))
        assertTrue(same("तुम ही हो", "[00:01.00]तुम ही हो"))
        assertFalse(same("तुम ही हो", "[00:01.00]केसरिया तेरा इश्क"))
    }
}
