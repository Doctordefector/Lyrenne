package com.lyrenne.android.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EqMathTest {
    /** Stock Android's five bands and range. */
    private val stock = listOf(60f, 230f, 910f, 3600f, 14000f)
    private val ten = listOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)

    // ------------------------------------------------------------ storing band levels

    @Test
    fun levelsSurviveTheRoundTrip() {
        val levels = listOf(-1500, -250, 0, 300, 1500)
        assertEquals("-1500,-250,0,300,1500", EqMath.encode(levels))
        assertEquals(levels, EqMath.decode(EqMath.encode(levels), 5))
    }

    @Test
    fun levelsFromAnotherDeviceAreNotForced() {
        assertNull(EqMath.decode("0,100,200", 5))
        assertNull(EqMath.decode(EqMath.encode(List(10) { 0 }), 5))
    }

    @Test
    fun unreadableLevelsGiveNothing() {
        assertNull(EqMath.decode("", 5))
        assertNull(EqMath.decode("   ", 5))
        assertNull(EqMath.decode("1,2,x,4,5", 5))
        assertNull(EqMath.decode("1,2,3,4,5", 0))
        assertEquals(listOf(1, 2, 3), EqMath.decode(" 1, 2 ,3 ", 3))
    }

    // ------------------------------------------------------------ clamping

    @Test
    fun levelsStayInTheDevicesRange() {
        assertEquals(1500, EqMath.clamp(2400, -1500, 1500))
        assertEquals(-1500, EqMath.clamp(-9000, -1500, 1500))
        assertEquals(300, EqMath.clamp(300, -1500, 1500))
        // A device reporting its range upside down does not throw
        assertEquals(300, EqMath.clamp(300, 1500, -1500))
    }

    @Test
    fun presetsAreClampedToANarrowRange() {
        val levels = EqMath.levelsFor(EqMath.preset("Bass boost")!!, stock, -300, 300)
        assertTrue(levels.all { it in -300..300 })
        assertEquals(300, levels[0])
    }

    // ------------------------------------------------------------ preset curves on the device's bands

    @Test
    fun theCurveIsReadOnALogAxis() {
        val pts = listOf(100f to 0f, 1000f to 10f)
        assertEquals(0f, EqMath.gainAt(pts, 100f), 1e-4f)
        assertEquals(10f, EqMath.gainAt(pts, 1000f), 1e-4f)
        // 316 Hz is halfway between 100 and 1000 on a log axis
        assertEquals(5f, EqMath.gainAt(pts, 316.2278f), 1e-3f)
        // Flat beyond the ends
        assertEquals(0f, EqMath.gainAt(pts, 20f), 1e-4f)
        assertEquals(10f, EqMath.gainAt(pts, 20000f), 1e-4f)
        assertEquals(0f, EqMath.gainAt(emptyList(), 440f), 0f)
    }

    @Test
    fun unsortedPointsReadTheSame() {
        val pts = listOf(1000f to 10f, 100f to 0f)
        assertEquals(5f, EqMath.gainAt(pts, 316.2278f), 1e-3f)
    }

    @Test
    fun bassBoostLiftsTheLowBandsOnlyOnStockBands() {
        val levels = EqMath.levelsFor(EqMath.preset("Bass boost")!!, stock, -1500, 1500)
        assertEquals(5, levels.size)
        assertTrue("60 Hz up: $levels", levels[0] in 500..600)
        assertTrue("230 Hz a little: $levels", levels[1] in 100..400)
        assertEquals(listOf(0, 0, 0), levels.drop(2))
    }

    @Test
    fun theSamePresetFitsTenBands() {
        val levels = EqMath.levelsFor(EqMath.preset("Bass boost")!!, ten, -1500, 1500)
        assertEquals(10, levels.size)
        assertEquals(600, levels[0])
        assertTrue(levels[0] >= levels[3])
        assertEquals(0, levels.last())
    }

    @Test
    fun trebleRisesAndVocalPeaksInTheMiddle() {
        val treble = EqMath.levelsFor(EqMath.preset("Treble")!!, stock, -1500, 1500)
        assertEquals(treble.sorted(), treble)
        assertEquals(500, treble.last())
        val vocal = EqMath.levelsFor(EqMath.preset("Vocal")!!, stock, -1500, 1500)
        assertTrue("$vocal", vocal[3] == vocal.max())
        assertTrue("$vocal", vocal[0] < 0)
    }

    @Test
    fun lateNightTamesBothEnds() {
        val levels = EqMath.levelsFor(EqMath.preset("late night quiet")!!, stock, -1500, 1500)
        assertTrue("$levels", levels.first() < 0)
        assertTrue("$levels", levels.last() < 0)
        assertTrue("$levels", levels[2] > 0)
    }

    @Test
    fun presetsAreGentleEnoughNotToClip() {
        EqMath.presets.forEach { p -> p.points.forEach { (_, db) -> assertTrue("${p.name} $db", db <= 6f) } }
    }

    // ------------------------------------------------------------ pills and labels

    @Test
    fun pillsListFlatThenLyrenneThenTheDevicesWithoutRepeats() {
        val names = EqMath.presetNames(listOf("Normal", "Flat", "Rock", "BASS BOOST", " ", "Jazz "))
        assertEquals(listOf("Flat", "Bass boost", "Vocal", "Treble", "Late night quiet", "Normal", "Rock", "Jazz"), names)
        assertEquals(5, EqMath.presetNames(emptyList()).size)
    }

    @Test
    fun gainsReadPlainly() {
        assertEquals("0 dB", EqMath.formatDb(0))
        assertEquals("+3.5 dB", EqMath.formatDb(350))
        assertEquals("-12 dB", EqMath.formatDb(-1200))
        assertEquals("-0.5 dB", EqMath.formatDb(-50))
        assertEquals("+15", EqMath.formatDb(1500, unit = false))
    }

    @Test
    fun frequenciesReadPlainly() {
        assertEquals("60 Hz", EqMath.formatHz(60f))
        assertEquals("230 Hz", EqMath.formatHz(230f))
        assertEquals("3.6 kHz", EqMath.formatHz(3600f))
        assertEquals("14 kHz", EqMath.formatHz(14000f))
        assertEquals("1 kHz", EqMath.formatHz(1000f))
    }
}
