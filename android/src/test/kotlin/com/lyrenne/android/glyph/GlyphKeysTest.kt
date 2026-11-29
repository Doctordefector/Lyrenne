package com.lyrenne.android.glyph

import com.lyrenne.android.audio.SpectralFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.ln

/**
 * GlyphKeys driven by synthetic light frames (33 ms each). The background is a loud, busy mix:
 * small random flux in both bands, the voice measure at an instrumental level.
 */
class GlyphKeysTest {
    private val frameMs = 33L
    private val rnd = Random(7)

    private fun music(
        lowFlux: Float = 1.5f, highFlux: Float = 1.2f, vocalDb: Float = -8f, loudDb: Float = -12f, lowDb: Float = -20f,
        // voiceFlux between words sits near 0.1 on real songs (GlyphEval): 0.2 with jitter here
        voiceFlux: Float = 0.2f, voiceDb: Float = -30f, airFlux: Float = 1.0f,
    ) = SpectralFrame(
        lowFlux = lowFlux + rnd.nextGaussian().toFloat() * 0.4f,
        highFlux = highFlux + rnd.nextGaussian().toFloat() * 0.4f,
        lowDb = lowDb, highDb = -22f,
        vocalDb = vocalDb + rnd.nextGaussian().toFloat() * 0.8f,
        voiceFlux = (voiceFlux + rnd.nextGaussian().toFloat() * 0.15f).coerceAtLeast(0f),
        voiceDb = voiceDb + rnd.nextGaussian().toFloat() * 0.5f,
        airFlux = (airFlux + rnd.nextGaussian().toFloat() * 0.4f).coerceAtLeast(0f),
        loudDb = loudDb,
    )

    /** A sung syllable every [everyMs] from [fromMs] to [toMs]: a jump into a vowel [vowelMs] long. */
    private fun singing(t: Long, fromMs: Long, toMs: Long, everyMs: Long = 400, vowelMs: Long = 200): SpectralFrame? {
        if (t !in fromMs until toMs) return null
        val into = (t - fromMs) % everyMs
        return when {
            into < frameMs -> music(voiceFlux = 8f, voiceDb = -16f, vocalDb = 1f)
            into < vowelMs -> music(voiceDb = -16f, vocalDb = 1f)
            else -> music(vocalDb = -2f)
        }
    }

    private class Lit(val kick: Boolean, val hit: Boolean, val voice: Boolean)

    private fun lit(g: GlyphKeys, out: IntArray) = Lit(
        kick = g.keys.kick.any { out[it] > 0 },
        hit = g.keys.hit.any { out[it] > 0 },
        voice = g.keys.voice.any { out[it] > 0 },
    )

    /** Runs [frames] through a Phone (3a) layout; returns what was lit each frame. */
    private fun run(frames: List<SpectralFrame?>, g: GlyphKeys = GlyphKeys(36)): List<Lit> =
        frames.mapIndexed { i, f -> lit(g, g.step(f, i * frameMs)) }

    /** Frames where a zone went from dark to lit: one flash each. */
    private fun flashes(lits: List<Lit>, zone: (Lit) -> Boolean) =
        lits.indices.filter { zone(lits[it]) && (it == 0 || !zone(lits[it - 1])) }

    private fun at(ms: Long) = (ms / frameMs).toInt()
    /** The first frame at or after [ms]. */
    private fun from(ms: Long) = ((ms + frameMs - 1) / frameMs).toInt()

    @Test
    fun everyPhoneGetsThreeDisjointZonesOnValidSegments() {
        for (zones in listOf(4, 6, 15, 26, 33, 36)) {
            val z = GlyphKeys(zones).keys
            assertTrue(z.all.all { r -> !r.isEmpty() && r.first >= 0 && r.last < zones })
            val segments = z.all.flatMap { it.toList() }
            assertEquals("zones overlap on $zones", segments.size, segments.toSet().size)
        }
    }

    @Test
    fun phone3aGivesTheLongStripToTheKick() {
        val z = GlyphKeys(36).keys
        assertEquals(0..19, z.kick)
        assertEquals(20..30, z.voice)
        assertEquals(31..35, z.hit)
    }

    @Test
    fun aKickPatternFlashesTheKickZoneOnEveryKick() {
        // 8 s, four on the floor at 120 BPM: a kick every 500 ms
        val kicks = (1..15).map { at(it * 500L) }.toSet()
        val frames = List(at(8000)) { i -> if (i in kicks) music(lowFlux = 11f, lowDb = -10f) else music() }
        val lits = run(frames)
        val kickFlashes = flashes(lits, Lit::kick)
        assertEquals(kicks.sorted(), kickFlashes)
        assertTrue("hit zone stays dark", lits.none { it.hit })
        assertTrue("voice zone stays dark", lits.none { it.voice })
    }

    @Test
    fun aHitIsAClickNotAGlow() {
        val frames = List(at(3000)) { i -> if (i == at(1000)) music(lowFlux = 11f, lowDb = -10f) else music() }
        val lits = run(frames)
        assertTrue(lits[at(1000)].kick)
        assertFalse("dark 200 ms after the hit", lits[at(1200)].kick)
    }

    @Test
    fun aSnareOnTwoAndFourFlashesTheHitZone() {
        val snares = (1..7).map { at(it * 1000L) }.toSet()
        val frames = List(at(8000)) { i -> if (i in snares) music(highFlux = 9f) else music() }
        val lits = run(frames)
        assertEquals(snares.sorted(), flashes(lits, Lit::hit))
        assertTrue(lits.none { it.kick })
    }

    @Test
    fun aHeldLowNoteHoldsItsZoneThenLetsGo() {
        val hit = at(1000)
        val frames = List(at(3000)) { i ->
            when {
                i == hit -> music(lowFlux = 11f, lowDb = -10f)
                i in hit + 1..at(1700) -> music(lowDb = -11f)      // an 808 still ringing
                else -> music(lowDb = -25f)
            }
        }
        val lits = run(frames)
        assertTrue("still lit 500 ms into the note", lits[at(1500)].kick)
        assertFalse("dark once it has faded", lits[at(1950)].kick)
    }

    @Test
    fun silenceLeavesEverythingDark() {
        val g = GlyphKeys(36)
        val nothing = List(at(3000)) { null } + List(at(3000)) { SpectralFrame() }
        assertTrue(run(nothing, g).none { it.kick || it.hit || it.voice })
    }

    @Test
    fun aQuietPassageLeavesTheBeatZonesDark() {
        // A loud chorus, then a soft verse 20 dB down whose hits are just as sharp relative to it
        val chorus = List(at(4000)) { i -> if (i % at(500) == 0) music(lowFlux = 11f, lowDb = -10f) else music() }
        val verse = List(at(4000)) { i ->
            if (i % at(500) == 0) music(lowFlux = 11f, highFlux = 9f, loudDb = -32f, lowDb = -30f) else music(loudDb = -32f)
        }
        val lits = run(chorus + verse)
        assertTrue(lits.take(chorus.size).any { it.kick })
        assertTrue(lits.drop(chorus.size + 8).none { it.kick || it.hit })
    }

    @Test
    fun theVocalZoneFlashesOnEverySyllableInTime() {
        // 3 s of band, then a syllable every 400 ms for 4 s, each a 200 ms vowel
        val frames = List(at(9000)) { i -> singing(i * frameMs, 3000, 7000) ?: music() }
        val lits = run(frames)
        assertTrue("dark before the singer", lits.take(at(3000)).none { it.voice })
        val starts = (0 until 10).map { from(3000 + it * 400L) }
        starts.forEach { s -> assertTrue("lit on the syllable at frame $s", lits[s].voice) }
        // Lit through each vowel, dark in the gap before the next word
        starts.forEach { s ->
            assertTrue(lits[s + at(150)].voice)
            assertFalse("dark between words after frame $s", lits[s + at(350)].voice)
        }
        assertTrue("dark after the singer", (at(7400) until at(9000)).none { lits[it].voice })
    }

    @Test
    fun aHeldWordHoldsTheLight() {
        val frames = List(at(4000)) { i ->
            when (val t = i * frameMs) {
                in 1000 until 1000 + frameMs -> music(voiceFlux = 8f, voiceDb = -16f, vocalDb = 1f)
                in 1000 until 2200 -> music(voiceDb = -16f, vocalDb = 1f)
                else -> music().also { t }
            }
        }
        val lits = run(frames)
        assertTrue("still lit 1 s into the note", lits[at(2000)].voice)
        assertFalse("dark once it ends", lits[at(2400)].voice)
    }

    @Test
    fun aSteadyCentredInstrumentNeverLightsTheVocalZone() {
        // A centred organ or pad filling the voice band for 15 s: loud and centred, but no syllables
        // (its tonal peaks hold still, so their flux stays at the floor)
        val frames = List(at(15000)) { music(vocalDb = 3f, voiceDb = -14f) }
        assertTrue(run(frames).none { it.voice })
    }

    @Test
    fun drumsAreNotWords() {
        // Kicks and snares lift the voice band as noise, not harmonic peaks: measured through the
        // analyzer they raise voiceFlux no higher than the bed under them (SpectrumTest)
        val frames = List(at(8000)) { i ->
            when {
                i % at(500) == 0 -> music(lowFlux = 11f, lowDb = -10f, voiceFlux = 0.4f)
                i % at(500) == at(250) -> music(highFlux = 9f, airFlux = 9f, voiceFlux = 0.4f)
                else -> music()
            }
        }
        val lits = run(frames)
        assertTrue(lits.any { it.kick } && lits.any { it.hit })
        assertTrue(lits.none { it.voice })
    }

    @Test
    fun neverAllThreeAtOnceAndBeatZonesTakeTurns() {
        val frames = List(at(12000)) { i ->
            val t = i * frameMs
            when {
                i % at(500) == 0 -> music(lowFlux = 11f, highFlux = 9f, lowDb = -10f)
                i % at(1000) == at(250) -> music(highFlux = 9f)
                else -> singing(t, 2000, 10000, everyMs = 330) ?: music()
            }
        }
        val lits = run(frames)
        assertTrue(lits.any { it.voice } && lits.any { it.kick } && lits.any { it.hit })
        lits.forEachIndexed { i, l ->
            assertFalse("frame $i has both beat zones", l.kick && l.hit)
            assertFalse("frame $i has all three", l.kick && l.hit && l.voice)
        }
    }

    @Test
    fun denseLoudMusicDoesNotStrobe() {
        // 20 s of a wall of sound: every frame's flux random and heavy tailed (exponential, mean 2)
        val r = Random(3)
        fun exp() = (-2.0 * ln(1 - r.nextDouble())).toFloat()
        val frames = List(at(20000)) { SpectralFrame(lowFlux = exp(), highFlux = exp(), lowDb = -12f, highDb = -14f, vocalDb = -8f, loudDb = -9f) }
        val lits = run(frames)
        val beats = flashes(lits) { it.kick || it.hit }
        assertTrue("${beats.size} flashes in 20 s", beats.size <= 20 * 3)
        beats.zipWithNext().forEach { (a, b) -> assertTrue("flashes ${(b - a) * frameMs} ms apart", (b - a) * frameMs >= 100) }
        val litShare = lits.count { it.kick || it.hit }.toFloat() / lits.size
        assertTrue("beat zones lit ${(litShare * 100).toInt()}% of the time", litShare < 0.25f)
    }

    @Test
    fun aNewSongIsJudgedOnItsOwn() {
        val g = GlyphKeys(36)
        // A very loud song...
        run(List(at(3000)) { music(loudDb = -4f) }, g)
        g.reset()
        // ...then one mastered at a normal level gets its kicks at once
        val next = List(at(2000)) { i -> if (i == at(1000)) music(lowFlux = 11f, lowDb = -10f, loudDb = -13f) else music(loudDb = -13f) }
        val lits = next.mapIndexed { i, f -> lit(g, g.step(f, 10_000 + i * frameMs)) }
        assertTrue(lits[at(1000)].kick)
    }
}
