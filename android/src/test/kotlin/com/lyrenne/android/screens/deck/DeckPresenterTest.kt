package com.lyrenne.android.screens.deck

import com.lyrenne.android.hardware.ExtraDisplay
import org.junit.Assert.assertEquals
import org.junit.Test

class DeckPresenterTest {
    private val bottom = ExtraDisplay(4, "Screen-2", 1240, 1080)
    private val hdmi = ExtraDisplay(7, "HDMI Screen", 1920, 1080)

    @Test
    fun opensOnTheExtraDisplayWhenWanted() {
        assertEquals(DeckAction.Open(bottom), deckAction(true, null, listOf(bottom), null, null))
    }

    @Test
    fun staysQuietWhenNotWantedOrNoDisplay() {
        assertEquals(DeckAction.None, deckAction(false, null, listOf(bottom), null, null))
        assertEquals(DeckAction.None, deckAction(true, null, emptyList(), null, null))
    }

    @Test
    fun closesWhenItsDisplayGoesAway() {
        assertEquals(DeckAction.Close, deckAction(true, 4, emptyList(), "Screen-2", null))
        assertEquals(DeckAction.Close, deckAction(true, 4, listOf(hdmi), "Screen-2", null))
        assertEquals(DeckAction.None, deckAction(true, 4, listOf(bottom), "Screen-2", null))
    }

    @Test
    fun comesBackOnTheSameScreenEvenWithANewId() {
        val returned = bottom.copy(id = 5)
        assertEquals(DeckAction.Open(returned), deckAction(true, null, listOf(hdmi, returned), "Screen-2", null))
        // A screen it never used: the first one
        assertEquals(DeckAction.Open(hdmi), deckAction(true, null, listOf(hdmi, returned), null, null))
    }

    @Test
    fun doesNotRetryARefusedDisplayUntilTheSetChanges() {
        assertEquals(DeckAction.None, deckAction(true, null, listOf(bottom), null, refused = listOf(bottom)))
        assertEquals(DeckAction.Open(bottom), deckAction(true, null, listOf(bottom, hdmi), null, refused = listOf(bottom)))
    }

    @Test
    fun neverOpensASecondDeckOverTheDeckActivity() {
        // Playback started from the deck activity on the bottom screen, with auto-open on
        assertEquals(DeckAction.None, deckAction(true, null, listOf(bottom), "Screen-2", null, activityOn = 4))
        // Another extra display is still free
        assertEquals(DeckAction.Open(hdmi), deckAction(true, null, listOf(bottom, hdmi), "Screen-2", null, activityOn = 4))
    }
}
