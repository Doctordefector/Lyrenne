package com.lyrenne.android.hardware

import org.junit.Assert.assertEquals
import org.junit.Test

class PostureTest {
    @Test
    fun noFoldIsFlat() {
        assertEquals(Posture.Flat, postureOf(emptyList(), 1080, 2400))
    }

    @Test
    fun aFlatOpenFoldIsFlat() {
        val fold = Fold(halfOpened = false, horizontal = true, left = 0, top = 1100, right = 1800, bottom = 1100)
        assertEquals(Posture.Flat, postureOf(listOf(fold), 1800, 2200))
    }

    @Test
    fun halfOpenWithAHorizontalHingeIsTabletop() {
        val fold = Fold(halfOpened = true, horizontal = true, left = 0, top = 1100, right = 1800, bottom = 1100)
        assertEquals(Posture.Tabletop(1100, 1100, 0.5f), postureOf(listOf(fold), 1800, 2200))
    }

    @Test
    fun aHingeWithAGapReportsBothEdgesAndItsMiddle() {
        val fold = Fold(halfOpened = true, horizontal = true, left = 0, top = 900, right = 1000, bottom = 1000)
        val p = postureOf(listOf(fold), 1000, 2000) as Posture.Tabletop
        assertEquals(900, p.hingeTopPx)
        assertEquals(1000, p.hingeBottomPx)
        assertEquals(0.475f, p.hingeFraction, 1e-6f)
    }

    @Test
    fun halfOpenWithAVerticalHingeIsBook() {
        val fold = Fold(halfOpened = true, horizontal = false, left = 900, top = 0, right = 900, bottom = 2000)
        assertEquals(Posture.Book(900, 900, 0.5f), postureOf(listOf(fold), 1800, 2000))
    }

    @Test
    fun theHalfOpenedFoldWinsOverOthers() {
        val flat = Fold(halfOpened = false, horizontal = false, left = 500, top = 0, right = 500, bottom = 2000)
        val half = Fold(halfOpened = true, horizontal = true, left = 0, top = 500, right = 1000, bottom = 500)
        assertEquals(Posture.Tabletop(500, 500, 0.25f), postureOf(listOf(flat, half), 1000, 2000))
    }

    @Test
    fun anUnmeasuredWindowIsFlat() {
        val fold = Fold(halfOpened = true, horizontal = true, left = 0, top = 500, right = 1000, bottom = 500)
        assertEquals(Posture.Flat, postureOf(listOf(fold), 0, 0))
    }

    @Test
    fun aFlatHingeIsStillKnownSoLayoutsCanSplitAtIt() {
        val fold = Fold(halfOpened = false, horizontal = false, left = 1086, top = 0, right = 1086, bottom = 2352)
        assertEquals(FoldState(Posture.Flat, fold), foldStateOf(listOf(fold), 2172, 2352))
    }

    @Test
    fun aHingeFarFromTheMiddleIsIgnored() {
        val edge = Fold(halfOpened = true, horizontal = true, left = 0, top = 0, right = 1000, bottom = 0)
        val third = Fold(halfOpened = false, horizontal = false, left = 700, top = 0, right = 700, bottom = 1600)
        assertEquals(FoldState(), foldStateOf(listOf(edge, third), 2100, 1600))
        assertEquals(FoldState(), foldStateOf(listOf(edge), 0, 0))
    }
}
