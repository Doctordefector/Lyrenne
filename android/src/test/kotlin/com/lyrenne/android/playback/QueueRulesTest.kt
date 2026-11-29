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
    fun shuffleTouchesOnlyTheSongsStillToCome() {
        val order = QueueRules.shuffleUpcoming(10, current = 3, random = Random(1))
        assertEquals((4 until 10).toSet(), order.toSet())
        assertEquals(6, order.size)
    }

    @Test
    fun shuffleOnStartsWithTheChosenSongThenEveryOtherOnce() {
        val order = QueueRules.shuffleFrom(8, start = 5, random = Random(2))
        assertEquals(5, order.first())
        assertEquals((0 until 8).toSet(), order.toSet())
        assertEquals(8, order.size)
    }

    @Test
    fun unshuffleRestoresTheOriginalOrderAndKeepsNewSongs() {
        val original = listOf("a", "b", "c", "d", "e")
        assertEquals(listOf("c", "d", "e", "new"), QueueRules.unshuffle(listOf("e", "new", "c", "d"), original))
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
