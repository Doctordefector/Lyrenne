package com.lyrenne.android.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ShellLayoutTest {
    @Test
    fun phonesStayPhones() {
        assertEquals(ShellLayout.Phone, shellLayoutFor(411f, 914f))
        assertEquals(ShellLayout.Phone, shellLayoutFor(360f, 780f))
    }

    @Test
    fun handheldScreensInLandscapeGetTheRail() {
        assertEquals(ShellLayout.Landscape, shellLayoutFor(731f, 411f))   // Thor top screen
        assertEquals(ShellLayout.Landscape, shellLayoutFor(827f, 720f))   // Thor bottom screen, app opened there
        assertEquals(ShellLayout.Landscape, shellLayoutFor(914f, 411f))   // a phone turned sideways
    }

    @Test
    fun onlyRealTabletsGetThePermanentPane() {
        assertEquals(ShellLayout.Tablet, shellLayoutFor(1280f, 800f))
        assertEquals(ShellLayout.Phone, shellLayoutFor(800f, 1280f).let { if (it == ShellLayout.Tablet) it else ShellLayout.Phone })
    }

    @Test
    fun anUnfoldedFoldableSplitsInTwo() {
        assertEquals(ShellLayout.Fold, shellLayoutFor(724f, 784f, centralFold = true))   // Honor Magic V6 inner screen
        assertEquals(ShellLayout.Fold, shellLayoutFor(784f, 724f, centralFold = true))   // turned on its side
        assertEquals(ShellLayout.Fold, shellLayoutFor(724f, 784f))                       // the same, no hinge reported
    }

    @Test
    fun aFlipPhonesFoldDoesNotSplitItsNarrowScreen() {
        assertEquals(ShellLayout.Phone, shellLayoutFor(411f, 960f, centralFold = true))
        assertEquals(ShellLayout.Landscape, shellLayoutFor(960f, 411f, centralFold = true))
    }

    @Test
    fun halfFoldedBrowsingKeepsThePlayerCard() {
        assertEquals(ShellLayout.Landscape, ShellLayout.Fold.inTabletop(784f, 724f))
        assertEquals(ShellLayout.Phone, ShellLayout.Fold.inTabletop(724f, 784f))
        assertEquals(ShellLayout.Phone, ShellLayout.Phone.inTabletop(411f, 960f))
    }
}
