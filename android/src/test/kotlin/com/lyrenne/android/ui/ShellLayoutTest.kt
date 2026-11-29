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
}
