package com.lyrenne.android.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class QueueRulesTest {
    private fun t(id: String) = Track(id, id, "", null, 0)

    @Test
    fun addToQueueGoesInFrontOfAutoplayPicks() {
        val ids = listOf("a", "b", "c", "x", "y")
        assertEquals(3, QueueRules.addIndex(ids, current = 1, autoplay = setOf("x", "y")))
        assertEquals(5, QueueRules.addIndex(ids, current = 1, autoplay = emptySet()))
        // An autoplay pick already played does not count
        assertEquals(3, QueueRules.addIndex(listOf("x", "a", "b"), current = 1, autoplay = setOf("x")))
    }

    @Test
    fun playNextIsStraightAfterTheCurrentSong() {
        assertEquals(2, QueueRules.nextIndex(1, 5))
        assertEquals(0, QueueRules.nextIndex(-1, 0))
    }

    @Test
    fun shuffleTakesTheWholeListNotJustWhatFollows() {
        val second = HashSet<Int>()
        repeat(300) {
            val order = QueueRules.shuffled(10, first = 7, random = Random(it))
            assertEquals(7, order.first())
            assertEquals((0 until 10).toList(), order.sorted())
            second += order[1]
        }
        assertEquals((0 until 10).toSet() - 7, second)
        assertEquals(4, QueueRules.shuffled(4, first = 3).size)
    }

    @Test
    fun shuffleKeepsAutoplayPicksBehindTheList() {
        repeat(50) { assertEquals(listOf(5, 6, 7), QueueRules.shuffled(8, first = 2, picks = setOf(5, 6, 7), random = Random(it)).takeLast(3)) }
        assertEquals(3, QueueRules.shuffled(4, first = 3, picks = setOf(2, 3)).first())
    }

    @Test
    fun shuffleOffRestoresTheListKeepsNewSongsAndTellsTwinsApart() {
        val shuffled = listOf("c", "a", "d", "b")
        assertEquals(listOf("a", "b", "c", "d"), QueueRules.unshuffled(shuffled, listOf("a", "b", "c", "d")).map { shuffled[it] })
        // "b" was removed since, "new" was queued
        assertEquals(listOf(2, 0, 3, 1), QueueRules.unshuffled(listOf("c", "new", "a", "a"), listOf("a", "b", "c", "a")))
    }

    @Test
    fun radioSkipsSongsAlreadyQueued() {
        val add = QueueRules.radioAdditions(listOf("a", "b"), listOf(t("b"), t("c"), t("c"), t("d")))
        assertEquals(listOf("c", "d"), add.map { it.id })
    }

    @Test
    fun autoplayFetchesOnTheLastSongOnly() {
        assertTrue(QueueRules.shouldAutoplay(true, current = 4, size = 5, repeat = Repeat.Off, openEnded = false))
        assertFalse(QueueRules.shouldAutoplay(true, current = 3, size = 5, repeat = Repeat.Off, openEnded = false))
        assertFalse(QueueRules.shouldAutoplay(false, current = 4, size = 5, repeat = Repeat.Off, openEnded = false))
    }

    @Test
    fun repeatHoldsAutoplayBackOnlyWhereItShould() {
        // Repeat One always does
        assertFalse(QueueRules.shouldAutoplay(true, 0, 1, Repeat.One, openEnded = true))
        // Repeat All on an album the listener chose: the album loops
        assertFalse(QueueRules.shouldAutoplay(true, 9, 10, Repeat.All, openEnded = false))
        // Repeat All left on, then one song played from search: it carries on (desktop issue #19)
        assertTrue(QueueRules.shouldAutoplay(true, 0, 1, Repeat.All, openEnded = true))
    }

    @Test
    fun autoplayHeaderSitsAtTheFirstPickStillToCome() {
        val ids = listOf("a", "x", "b", "y")
        assertEquals(3, QueueRules.autoplayStart(ids, current = 1, autoplay = setOf("x", "y")))
        assertEquals(-1, QueueRules.autoplayStart(ids, current = 3, autoplay = setOf("x", "y")))
    }
}
