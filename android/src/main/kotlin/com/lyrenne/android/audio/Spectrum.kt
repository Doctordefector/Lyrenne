package com.lyrenne.android.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin

/**
 * What one short slice of music looks like to the lights. Flux values are spectral flux: the
 * average rise, in dB per frequency bin, since about 23 ms earlier, counting only bins that got
 * louder. A drum hit is a sudden rise across its band; a loud but steady sound has no flux at all,
 * which is why the lights use this instead of loudness.
 */
data class SpectralFrame(
    /** Kick and low punch, 40 to 150 Hz. */
    val lowFlux: Float = 0f,
    /** Snare, clap and hat transients, 1.5 to 12 kHz. */
    val highFlux: Float = 0f,
    /** Band levels in dBFS, for telling a ringing note from one that died away. */
    val lowDb: Float = SILENT_DB,
    val highDb: Float = SILENT_DB,
    /**
     * Voice band (300 Hz to 3.4 kHz) against everything else above 150 Hz, in dB, counting only the part of the
     * voice band that sits in the centre of the stereo image. Lead vocals are mixed to the centre
     * in almost every genre; guitars, strings and reverb mostly are not, so removing the side
     * channel takes a lot of the non-vocal energy out of that band.
     */
    val vocalDb: Float = SILENT_DB,
    /**
     * Syllables: the rise in the centre-panned voice band (300 Hz to 3.4 kHz), counted only in its
     * tonal peaks. A voice is harmonic, so a word starting lifts narrow peaks at its harmonics; a
     * kick's click, a snare or a hat lifts the whole band as noise and has almost no peaks. A held
     * pad or organ is steady and lifts nothing, which keeps the vocal zone from sitting lit.
     */
    val voiceFlux: Float = 0f,
    /** Centre voice band level in dBFS, for holding a sung note while it rings. */
    val voiceDb: Float = SILENT_DB,
    /** Cymbal and sibilance air, 6 to 14 kHz: a drum hit rises here too, a vowel does not. */
    val airFlux: Float = 0f,
    /** Whole slice, dBFS. */
    val loudDb: Float = SILENT_DB,
    /** Linear band magnitudes for the visualizer's bars: bass, mids, treble. */
    val bass: Float = 0f,
    val mid: Float = 0f,
    val treble: Float = 0f,
)

const val SILENT_DB = -100f

/**
 * Turns stereo PCM into [SpectralFrame]s: a 2048-point FFT every 512 samples (about 86 a second at
 * 44.1 kHz), Hann windowed. Mid (L+R) and side (L-R) share one complex FFT (mid as the real part,
 * side as the imaginary part, separated afterwards by conjugate symmetry), so the stereo split
 * costs nothing extra. Pure Kotlin, no Android, so it is tested with synthetic signals.
 */
class SpectralAnalyzer(private val sampleRate: Int, val size: Int = 2048) {
    init { require(size >= 64 && size and (size - 1) == 0) { "size must be a power of two" } }

    private val half = size / 2
    private val window = FloatArray(size) { (0.5 - 0.5 * cos(2 * PI * it / size)).toFloat() }
    // Full-scale sine reads 0 dB: amplitude A gives |X| = A * sum(window) / 2, and its power leaks
    // over the window's noise bandwidth (1.5 bins for Hann), so band sums divide that back out
    private val norm = run {
        val sum = window.sum().toDouble()
        val enbw = size * window.sumOf { (it * it).toDouble() } / (sum * sum)
        (2.0 / sum) * (2.0 / sum) / enbw
    }.toFloat()
    private val re = FloatArray(size)
    private val im = FloatArray(size)
    private val cosT = FloatArray(half) { cos(2 * PI * it / size).toFloat() }
    private val sinT = FloatArray(half) { sin(2 * PI * it / size).toFloat() }
    private val bitRev = IntArray(size).also { r ->
        val bits = Integer.numberOfTrailingZeros(size)
        for (i in 0 until size) r[i] = Integer.reverse(i) ushr (32 - bits)
    }

    private fun bin(hz: Float) = (hz * size / sampleRate).toInt().coerceIn(1, half - 1)
    private val low = bin(40f)..bin(150f)
    private val high = bin(1500f)..bin(12000f)
    private val voice = bin(300f)..bin(3400f)
    private val air = bin(6000f)..bin(14000f)
    private val aboveBass = bin(150f)..bin(16000f)
    private val all = bin(40f)..bin(16000f)
    private val bassBand = bin(40f)..bin(250f)
    private val midBand = bin(250f)..bin(4000f)
    private val trebleBand = bin(4000f)..bin(16000f)

    // Log spectra of the last LAG frames, so flux compares against ~23 ms ago, not the previous
    // hop: with 75% overlap neighbouring frames are nearly the same audio
    private val history = Array(LAG) { FloatArray(half) { FLOOR_DB } }
    private var historyHead = 0
    private val logNow = FloatArray(half)
    // The same for the centre of the voice band (mid minus side), for syllable flux
    private val centreHistory = Array(LAG) { FloatArray(half) { FLOOR_DB } }
    private val centreNow = FloatArray(half)
    private val powMid = FloatArray(half)
    private val powSide = FloatArray(half)

    /** [mid] and [side] hold the last [size] samples, oldest first; [side] may be null for mono. */
    fun analyze(mid: FloatArray, side: FloatArray?): SpectralFrame {
        for (i in 0 until size) {
            val j = bitRev[i]
            re[j] = mid[i] * window[i]
            im[j] = (side?.get(i) ?: 0f) * window[i]
        }
        fft()
        for (k in 1 until half) {
            val zr = re[k]; val zi = im[k]
            val cr = re[size - k]; val ci = -im[size - k]   // conj(Z[N-k])
            val mr = (zr + cr) / 2; val mi = (zi + ci) / 2   // M = (Z + conj Z[N-k]) / 2
            val sr = (zi - ci) / 2; val si = (cr - zr) / 2   // S = (Z - conj Z[N-k]) / 2i
            powMid[k] = (mr * mr + mi * mi) * norm
            powSide[k] = (sr * sr + si * si) * norm
        }
        val lag = history[historyHead]   // the oldest frame kept, LAG hops back
        for (k in 1 until half) logNow[k] = max(FLOOR_DB, 10f * log10(powMid[k] + 1e-12f))
        val centreLag = centreHistory[historyHead]
        var centrePow = 0f
        for (k in (voice.first - PEAK_REACH).coerceAtLeast(1)..(voice.last + PEAK_REACH).coerceAtMost(half - 1)) {
            val c = max(0f, powMid[k] - powSide[k])
            if (k in voice) centrePow += c
            centreNow[k] = max(FLOOR_DB, 10f * log10(c + 1e-12f))
        }
        var voiceFlux = 0f
        // Only rises past ordinary noise wobble count, and they add up: a voice lifts a dozen
        // harmonics at once, a noise peak here and there lifts one
        for (k in voice) if (isTonalPeak(k)) voiceFlux += max(0f, centreNow[k] - centreLag[k] - NOISE_RISE_DB)
        voiceFlux /= VOICE_FLUX_SCALE
        val frame = SpectralFrame(
            lowFlux = flux(low, lag),
            highFlux = flux(high, lag),
            lowDb = db(sum(powMid, low)),
            highDb = db(sum(powMid, high)),
            vocalDb = vocal(),
            voiceFlux = voiceFlux,
            voiceDb = db(centrePow),
            airFlux = flux(air, lag),
            loudDb = db(sum(powMid, all)),
            bass = kotlin.math.sqrt(sum(powMid, bassBand)),
            mid = kotlin.math.sqrt(sum(powMid, midBand)),
            treble = kotlin.math.sqrt(sum(powMid, trebleBand)),
        )
        logNow.copyInto(lag)
        centreNow.copyInto(centreLag)
        historyHead = (historyHead + 1) % LAG
        return frame
    }

    /** A bin standing [PEAK_DB] above its surroundings (two to [PEAK_REACH] bins either side): a harmonic. */
    private fun isTonalPeak(k: Int): Boolean {
        val v = centreNow[k]
        if (v < centreNow[k - 1] || v < centreNow[k + 1]) return false
        var sum = 0f
        var n = 0
        for (d in 2..PEAK_REACH) {
            if (k - d >= 1) { sum += centreNow[k - d]; n++ }
            if (k + d < half) { sum += centreNow[k + d]; n++ }
        }
        return n > 0 && v - sum / n >= PEAK_DB
    }

    private fun flux(band: IntRange, lag: FloatArray): Float {
        var s = 0f
        for (k in band) s += max(0f, logNow[k] - lag[k])
        return s / (band.last - band.first + 1)
    }

    private fun vocal(): Float {
        var centre = 0f
        for (k in voice) centre += max(0f, powMid[k] - powSide[k])
        // Against everything above the bass: a kick or an 808 under a word must not make the voice
        // look absent
        var rest = 0f
        for (k in aboveBass) if (k !in voice) rest += powMid[k]
        return db(centre) - db(rest)
    }

    private fun sum(p: FloatArray, band: IntRange): Float {
        var s = 0f
        for (k in band) s += p[k]
        return s
    }

    private fun db(p: Float) = max(SILENT_DB, 10f * log10(p + 1e-12f))

    /** In-place iterative radix-2 FFT; input already in bit-reversed order. */
    private fun fft() {
        var len = 2
        while (len <= size) {
            val step = size / len
            val h = len / 2
            var i = 0
            while (i < size) {
                for (j in 0 until h) {
                    val wr = cosT[j * step]
                    val wi = -sinT[j * step]
                    val a = i + j
                    val b = a + h
                    val tr = re[b] * wr - im[b] * wi
                    val ti = re[b] * wi + im[b] * wr
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                }
                i += len
            }
            len *= 2
        }
    }

    companion object {
        const val HOP = 512
        private const val LAG = 2
        // Bins quieter than this count as silence, so a hit after a pause rises by a bounded amount
        private const val FLOOR_DB = -80f
        private const val PEAK_REACH = 4
        private const val PEAK_DB = 10f
        private const val NOISE_RISE_DB = 6f
        private const val VOICE_FLUX_SCALE = 20f
    }
}
