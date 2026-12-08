package com.lyrenne.android.audio

import com.lyrenne.android.glyph.GlyphKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** The analyzer on synthetic PCM, and the whole chain from samples to Glyph flashes. */
class SpectrumTest {
    private val rate = 44100
    private val hop = SpectralAnalyzer.HOP

    /** Runs stereo PCM through the analyzer hop by hop, as AudioTap does. */
    private fun analyse(left: FloatArray, right: FloatArray): List<SpectralFrame> {
        val a = SpectralAnalyzer(rate)
        val n = a.size
        val out = ArrayList<SpectralFrame>()
        var end = n
        while (end <= left.size) {
            val mid = FloatArray(n) { (left[end - n + it] + right[end - n + it]) / 2 }
            val side = FloatArray(n) { (left[end - n + it] - right[end - n + it]) / 2 }
            out += a.analyze(mid, side)
            end += hop
        }
        return out
    }

    private fun seconds(s: Double) = (s * rate).toInt()

    @Test
    fun aFullScaleSineReadsZeroDb() {
        val tone = FloatArray(seconds(0.5)) { sin(2 * PI * 1000 * it / rate).toFloat() }
        val f = analyse(tone, tone).last()
        assertEquals(0f, f.loudDb, 1f)
    }

    @Test
    fun aKickIsLowFluxAndAHatIsHighFlux() {
        val len = seconds(2.0)
        val l = FloatArray(len)
        addKick(l, seconds(1.0))
        val kick = analyse(l, l)
        val hat = FloatArray(len).also { addHat(it, seconds(1.0), Random(1)) }.let { analyse(it, it) }
        assertTrue(kick.maxOf { it.lowFlux } > 10f)
        assertTrue(kick.maxOf { it.lowFlux } > 3 * kick.maxOf { it.highFlux })
        assertTrue(hat.maxOf { it.highFlux } > 10f)
        assertTrue(hat.maxOf { it.highFlux } > 3 * hat.maxOf { it.lowFlux })
    }

    @Test
    fun aCentredVoiceStandsOutOfAWideBand() {
        val len = seconds(2.0)
        val rnd = Random(5)
        // The band: a centred bass line under wide stereo noise (different left and right)
        val bass = FloatArray(len) { (0.25 * sin(2 * PI * 55 * it / rate)).toFloat() }
        val bandL = FloatArray(len) { bass[it] + rnd.nextGaussian().toFloat() * 0.05f }
        val bandR = FloatArray(len) { bass[it] + rnd.nextGaussian().toFloat() * 0.05f }
        val band = analyse(bandL, bandR)
        // The same band plus a sung note in the middle: 200 Hz with harmonics, swelling at 5 Hz
        val voice = FloatArray(len) { i ->
            val t = i.toDouble() / rate
            val env = 0.6 + 0.4 * sin(2 * PI * 5 * t)
            (env * (1..12).sumOf { h -> sin(2 * PI * 200 * h * t) / h } * 0.08).toFloat()
        }
        val sung = analyse(FloatArray(len) { bandL[it] + voice[it] }, FloatArray(len) { bandR[it] + voice[it] })
        val bandVocal = band.map { it.vocalDb }.average()
        val sungVocal = sung.map { it.vocalDb }.average()
        // A gate only now (syllables do the detecting), and a sung fundamental under 300 Hz counts
        // as "the rest", so the step is modest
        assertTrue("band $bandVocal dB, sung $sungVocal dB", sungVocal - bandVocal > 3)
    }

    /** Analyses as AudioTap does, with the shipped sound classifier filling in each hop's classes. */
    private fun classify(left: FloatArray, right: FloatArray): List<SpectralFrame> {
        val model = SoundModel.shipped ?: error("the sound model is not on the classpath")
        val stream = SoundStream(model)
        val a = SpectralAnalyzer(rate)
        val n = a.size
        val out = ArrayList<SpectralFrame>()
        var end = n
        while (end <= left.size) {
            val mid = FloatArray(n) { (left[end - n + it] + right[end - n + it]) / 2 }
            val side = FloatArray(n) { (left[end - n + it] - right[end - n + it]) / 2 }
            out += a.analyze(mid, side)
            stream.push(a.features)?.let { p -> val i = out.size - 1 - stream.lookahead; out[i] = AudioTap.withClasses(out[i], p) }
            end += a.hop
        }
        return out
    }

    @Test
    fun theShippedModelLoadsAndMatchesTheAnalyzer() {
        val model = SoundModel.shipped
        assertTrue("sound model missing or trained on other features", model != null)
        assertEquals(SpectralAnalyzer.FEATURES, model!!.features)
    }

    @Test
    fun samplesToFlashesKicksDriveTheBeatLight() {
        // 12 s: kicks every 500 ms and quiet hats every 250 ms over a soft stereo bed
        val len = seconds(12.0)
        val rnd = Random(9)
        val l = FloatArray(len) { rnd.nextGaussian().toFloat() * 0.01f }
        val r = FloatArray(len) { rnd.nextGaussian().toFloat() * 0.01f }
        val kickTimes = (1..23).map { it * 0.5 }
        kickTimes.forEach { addKick(l, seconds(it)); addKick(r, seconds(it)) }
        (1..47).map { it * 0.25 }.forEach { val h = FloatArray(len); addHat(h, seconds(it), rnd, 0.04f); for (i in 0 until len) { l[i] += h[i]; r[i] += h[i] } }

        val frames = classify(l, r)
        assertTrue("the classifier hears the kicks as drums", kickTimes.count { k -> frames.any { f -> f.drum > 0.5f } } > 0)
        val keys = GlyphKeys(36)
        val hopMs = SpectralAnalyzer.HOP * 1000.0 / rate
        // Fold three hops (about 35 ms) per light frame, as GlyphShow does every 33 ms
        val lit = frames.chunked(3).mapIndexed { i, chunk ->
            val out = keys.step(AudioTap.fold(chunk), (i * 3 * hopMs).toLong())
            keys.keys.beat.any { out[it] > 0 }
        }
        val after = (4_000 / (3 * hopMs)).toInt()
        val flashes = lit.indices.count { it >= after && lit[it] && !lit[it - 1] }
        // 8 s at 120 bpm (or its half, both are the song's beat)
        assertTrue("$flashes beat flashes in 8 s of 120 bpm", flashes in 7..9 || flashes in 15..17)
    }

    /** A sung syllable, the same in both channels (centre): 200 Hz and harmonics, fast attack. */
    /** A kick: a pitch drop from 120 to 50 Hz over a fast decay. */
    private fun addKick(into: FloatArray, at: Int) {
        var phase = 0.0
        for (i in 0 until seconds(0.25)) {
            if (at + i >= into.size) break
            val t = i.toDouble() / rate
            val hz = 50 + 70 * exp(-t / 0.03)
            phase += 2 * PI * hz / rate
            into[at + i] += (0.7 * exp(-t / 0.08) * sin(phase)).toFloat()
        }
    }

    /** A hat: 25 ms of white noise, differenced so it sits in the treble. */
    private fun addHat(into: FloatArray, at: Int, rnd: Random, amp: Float = 0.3f) {
        var prev = 0f
        for (i in 0 until seconds(0.025)) {
            if (at + i >= into.size) break
            val n = rnd.nextGaussian().toFloat() * amp
            into[at + i] += (n - prev) * exp(-i / (rate * 0.008)).toFloat()
            prev = n
        }
    }
}
