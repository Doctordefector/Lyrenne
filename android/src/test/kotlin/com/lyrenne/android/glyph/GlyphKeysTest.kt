package com.lyrenne.android.glyph

import com.lyrenne.android.audio.SpectralFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * GlyphKeys driven by synthetic light frames (33 ms each) carrying the sound classifier's
 * probabilities directly, so the lights' rules are tested apart from the classifier.
 */
class GlyphKeysTest {
    private val frameMs = 33L
    private val rnd = Random(7)

    /** A busy background: small random probabilities, nothing crossing a threshold. */
    private fun music(voice: Float = 0f, drum: Float = 0f, note: Float = 0f, sung: Float = 0.2f) = SpectralFrame(
        voice = (voice + rnd.nextFloat() * 0.08f).coerceAtMost(1f),
        drum = (drum + rnd.nextFloat() * 0.08f).coerceAtMost(1f),
        note = (note + rnd.nextFloat() * 0.08f).coerceAtMost(1f),
        sung = sung,
    )

    private class Lit(val beat: Boolean, val words: Boolean, val notes: Boolean)

    private fun run(frames: List<SpectralFrame?>, hints: (Long) -> LyricHint = { LyricHint.Unknown }, g: GlyphKeys = GlyphKeys(36)): List<Lit> =
        frames.mapIndexed { i, f ->
            val t = 10_000 + i * frameMs
            val out = g.step(f, t, hints(t))
            Lit(g.keys.beat.any { out[it] > 0 }, g.keys.words.any { out[it] > 0 }, g.keys.notes.any { out[it] > 0 })
        }

    /** Frame indexes where a light went from dark to lit: one flash each. */
    private fun flashes(lits: List<Lit>, light: (Lit) -> Boolean) =
        lits.indices.filter { light(lits[it]) && (it == 0 || !light(lits[it - 1])) }

    /** Frames with an attack of [kind] every [everyMs]; the attack lasts one frame. */
    private fun pulse(seconds: Double, everyMs: Long, from: Double = 0.0, to: Double = seconds, kind: (SpectralFrame) -> SpectralFrame) =
        (0 until (seconds * 1000 / frameMs).toInt()).map { i ->
            val t = i * frameMs
            val inRange = t >= from * 1000 && t < to * 1000
            if (inRange && t % everyMs < frameMs) kind(music()) else music()
        }

    @Test
    fun zonesSplitEveryKnownPhoneIntoThreeLights() {
        for (zones in listOf(15, 26, 33, 36, 7, 3)) {
            val z = GlyphKeys.zonesFor(zones)
            val all = z.all.flatMap { it.toList() }
            assertEquals("zones overlap on $zones", all.size, all.toSet().size)
            assertTrue("zone out of range on $zones", all.all { it in 0 until zones })
            assertTrue("an empty light on $zones", z.all.all { !it.isEmpty() })
        }
        // The biggest zone keeps the beat
        val z = GlyphKeys.zonesFor(36)
        assertTrue(z.beat.count() > z.words.count() && z.words.count() > z.notes.count())
    }

    @Test
    fun drumsOnTheBeatLightTheBeatOncePerBeat() {
        val frames = pulse(12.0, 495) { it.copy(drum = 0.9f) }
        val lit = run(frames)
        val beats = flashes(lit) { it.beat }
        // After it has locked (a couple of seconds), one flash per beat, no doubles
        val late = beats.filter { it * frameMs > 4_000 }
        val expected = (12_000 - 4_000) / 495
        assertTrue("${late.size} beat flashes for ~$expected beats", late.size in expected - 1..expected + 1)
        assertTrue("two beat flashes too close", late.zipWithNext().all { (a, b) -> (b - a) * frameMs >= 300 })
    }

    @Test
    fun theBeatCarriesOnThroughABarWithNoDrums() {
        // Drums every 495 ms for 10 s, then 2 s with none, then back
        val frames = pulse(14.0, 495) { it.copy(drum = 0.9f) }.mapIndexed { i, f ->
            if (i * frameMs in 10_000L until 12_000L) music() else f
        }
        val beats = flashes(run(frames)) { it.beat }.map { it * frameMs }
        val inGap = beats.count { it in 10_100L until 12_000L }
        assertTrue("$inGap beats in the 2 s gap", inGap in 3..5)
    }

    @Test
    fun aSongWithNoDrumsStillHasABeat() {
        // Strummed chords every 600 ms: notes, no drums at all
        val frames = pulse(12.0, 600) { it.copy(note = 0.85f) }
        val g = GlyphKeys(36)
        val beats = flashes(run(frames, g = g)) { it.beat }.filter { it * frameMs > 4_000 }
        assertEquals(100.0, g.bpm, 4.0)
        assertTrue("${beats.size} beats in 8 s at 100 bpm", beats.size in 12..14)
    }

    @Test
    fun noBeatInSilence() {
        val lit = run(List(200) { null })
        assertTrue(lit.none { it.beat || it.words || it.notes })
    }

    @Test
    fun lineTimedLyricsLetVoiceOnsetsThroughOnlyInsideLines() {
        // A voice onset every 400 ms for 8 s; the lyrics say the line runs from 2 s to 5 s
        val frames = pulse(8.0, 400) { it.copy(voice = 0.9f, sung = 0.9f) }
        val hint = { t: Long ->
            val s = t - 10_000
            if (s in 2_000L until 5_000L) LyricHint.Singing(wordStart = false, inWord = null) else LyricHint.Instrumental
        }
        val words = flashes(run(frames, hint)) { it.words }.map { it * frameMs }
        assertTrue("words outside the line", words.all { it in 2_000L until 5_150L })
        assertTrue("${words.size} words in the line", words.size in 6..8)
    }

    @Test
    fun withNoLyricsTheClassifierMustHearSinging() {
        // Voice-like onsets the classifier does not believe are singing (a lead synth, say)
        val notSung = pulse(6.0, 400) { it.copy(voice = 0.9f, sung = 0.2f) }
        assertTrue(flashes(run(notSung)) { it.words }.isEmpty())
        val sung = pulse(6.0, 400) { it.copy(voice = 0.9f) }.map { it.copy(sung = 0.9f) }
        assertTrue(flashes(run(sung)) { it.words }.size >= 12)
    }

    @Test
    fun wordTimedLyricsFlashEachWordAndHoldItWhileSung() {
        // Words of 300 ms starting every 500 ms
        val hint = { t: Long ->
            val s = (t - 10_000) % 500
            LyricHint.Singing(wordStart = s < frameMs, inWord = s < 300)
        }
        val lit = run(List(120) { music() }, hint)
        val words = flashes(lit) { it.words }
        assertEquals((120 * frameMs / 500).toDouble(), words.size.toDouble(), 1.0)
        // Held through the word, dark between words
        val first = words[1]
        assertTrue((first until first + 8).all { lit[it].words })
        assertTrue((first + 11 until first + 14).none { lit[it].words })
    }

    @Test
    fun notesLightTheInstrumentsUnlessTheyAreTheVoice() {
        val notes = pulse(6.0, 350) { it.copy(note = 0.9f) }
        assertTrue(flashes(run(notes)) { it.notes }.size >= 14)
        // The same onsets but the classifier hears them as a voice first
        val voiced = pulse(6.0, 350) { it.copy(note = 0.7f, voice = 0.9f) }
        assertTrue(flashes(run(voiced)) { it.notes }.isEmpty())
    }

    @Test
    fun allThreeLightsCanShowTogether() {
        val frames = pulse(10.0, 500) { it.copy(drum = 0.9f, note = 0.6f, voice = 0.3f) }.mapIndexed { i, f ->
            if (i % 15 == 3) f.copy(voice = 0.9f, sung = 0.9f, note = 0.1f) else f
        }
        val lit = run(frames, { LyricHint.Singing(false, null) })
        assertTrue(flashes(lit) { it.beat }.isNotEmpty())
        assertTrue(flashes(lit) { it.words }.isNotEmpty())
        assertTrue(flashes(lit) { it.notes }.isNotEmpty())
    }
}
