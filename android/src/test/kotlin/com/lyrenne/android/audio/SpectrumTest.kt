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

    @Test
    fun samplesToFlashesKicksLightTheKickZone() {
        // 6 s: kicks every 500 ms and quiet hats every 250 ms over a soft stereo bed
        val len = seconds(6.0)
        val rnd = Random(9)
        val l = FloatArray(len) { rnd.nextGaussian().toFloat() * 0.01f }
        val r = FloatArray(len) { rnd.nextGaussian().toFloat() * 0.01f }
        val kickTimes = (1..11).map { it * 0.5 }
        kickTimes.forEach { addKick(l, seconds(it)); addKick(r, seconds(it)) }
        (1..23).map { it * 0.25 }.forEach { val h = FloatArray(len); addHat(h, seconds(it), rnd, 0.04f); for (i in 0 until len) { l[i] += h[i]; r[i] += h[i] } }

        val frames = analyse(l, r)
        val keys = GlyphKeys(36)
        // Fold three hops (about 35 ms) per light frame, as GlyphShow does every 33 ms
        val lit = frames.chunked(3).mapIndexed { i, chunk ->
            val out = keys.step(AudioTap.fold(chunk), i * 35L)
            keys.keys.kick.any { out[it] > 0 }
        }
        val flashes = lit.indices.count { lit[it] && (it == 0 || !lit[it - 1]) }
        assertTrue("$flashes kick flashes for ${kickTimes.size} kicks", flashes in kickTimes.size - 1..kickTimes.size)
    }

    @Test
    fun samplesToFlashesWordsLightTheVocalZoneAndDrumsDoNot() {
        val len = seconds(6.0)
        val rnd = Random(11)
        val l = FloatArray(len) { rnd.nextGaussian().toFloat() * 0.02f }
        val r = FloatArray(len) { rnd.nextGaussian().toFloat() * 0.02f }
        // Drums all the way through
        (1..11).map { it * 0.5 }.forEach { addKick(l, seconds(it)); addKick(r, seconds(it)) }
        (1..11).map { it * 0.5 + 0.25 }.forEach { val h = FloatArray(len); addHat(h, seconds(it), rnd, 0.2f); for (i in 0 until len) { l[i] += h[i]; r[i] += h[i] } }
        // Words from 3 s: a centred 200 Hz voice, a syllable every 400 ms, each 250 ms long
        val words = (0 until 7).map { 3.0 + it * 0.4 }
        words.forEach { start -> addSyllable(l, r, seconds(start), seconds(0.25)) }

        val keys = GlyphKeys(36)
        val voice = analyse(l, r).chunked(3).mapIndexed { i, chunk ->
            val out = keys.step(AudioTap.fold(chunk), i * 35L)
            keys.keys.voice.any { out[it] > 0 }
        }
        val frameOf = { s: Double -> (s * 1000 / 35).toInt() }
        assertTrue("no voice before the words", voice.take(frameOf(2.9)).none { it })
        val lit = words.count { w -> (frameOf(w)..frameOf(w + 0.15)).any { voice.getOrElse(it) { false } } }
        assertTrue("$lit of ${words.size} syllables lit the vocal zone", lit >= words.size - 1)
    }

    /** A sung syllable, the same in both channels (centre): 200 Hz and harmonics, fast attack. */
    private fun addSyllable(l: FloatArray, r: FloatArray, at: Int, length: Int) {
        for (i in 0 until length) {
            if (at + i >= l.size) break
            val t = i.toDouble() / rate
            val env = minOf(1.0, t / 0.01) * minOf(1.0, (length - i).toDouble() / (rate * 0.03))
            val v = (env * (1..12).sumOf { h -> sin(2 * PI * 200 * h * t) / h } * 0.12).toFloat()
            l[at + i] += v; r[at + i] += v
        }
    }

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
