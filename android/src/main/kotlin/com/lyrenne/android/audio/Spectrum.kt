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
    /**
     * Tonal onsets: the rise of tonal peaks (harmonics) anywhere from 60 Hz to 5 kHz in the whole
     * mix. A struck chord, a piano key, a synth stab or a sung word all lift peaks; a drum lifts
     * the band as noise and barely registers. One of the classifier's inputs.
     */
    val noteFlux: Float = 0f,
    /**
     * The same rise in the side channel (left minus right), 150 Hz to 5 kHz. Lead vocals sit in
     * the centre; guitars, keys, strings and pads are usually spread, so this is mostly
     * instruments.
     */
    val sideNoteFlux: Float = 0f,
    /** Tonal rises from 50 to 280 Hz: bass notes, which no lead voice sings. */
    val bassNoteFlux: Float = 0f,
    /** Whole slice, dBFS. */
    val loudDb: Float = SILENT_DB,
    /**
     * [SoundModel]'s judgement, each 0..1: a voice starts here, a drum hit, an instrument note,
     * and someone is singing. All 0 until the model has heard the hops after this one.
     */
    val voice: Float = 0f,
    val drum: Float = 0f,
    val note: Float = 0f,
    val sung: Float = 0f,
    /** A kick drum starts here, 0..1; -1 when the model has no kick output (version 2 models). */
    val kick: Float = -1f,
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

    /**
     * Samples between slices: [HOP] at 44.1 kHz, the same 11.6 ms at any other rate (YouTube's Opus
     * streams decode at 48 kHz), so the sound classifier's context spans the time it was trained on.
     */
    val hop = Math.round(HOP * sampleRate / 44100.0).toInt()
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
    private val notes = bin(60f)..bin(5000f)
    private val sideNotes = bin(150f)..bin(5000f)
    private val bassNotes = bin(50f)..bin(280f)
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
    // And for the side channel, for spread instruments
    private val sideHistory = Array(LAG) { FloatArray(half) { FLOOR_DB } }
    private val sideNow = FloatArray(half)
    private val powMid = FloatArray(half)
    private val powSide = FloatArray(half)

    // The sound classifier's view ([features]): BANDS log-spaced bands, mid and side
    private val bands: Array<IntRange> = run {
        val edges = (0..BANDS).map { bin((40.0 * Math.pow(16000.0 / 40.0, it / BANDS.toDouble())).toFloat()) }
        Array(BANDS) { b -> edges[b]..max(edges[b], edges[b + 1] - 1) }
    }
    private val bandMid = FloatArray(BANDS)
    private val bandSide = FloatArray(BANDS)
    private val bandCentre = FloatArray(BANDS)
    private val bandCentreHistory = Array(LAG) { FloatArray(BANDS) { FLOOR_DB } }
    private val bandMidHistory = Array(LAG) { FloatArray(BANDS) { FLOOR_DB } }
    private val bandSideHistory = Array(LAG) { FloatArray(BANDS) { FLOOR_DB } }
    private val bandAvg = FloatArray(BANDS)
    private var loudAvg = 0f
    private var averaged = false

    /**
     * What the last [analyze] heard, as the sound classifier ([SoundClasses]) reads it:
     * [FEATURES] numbers, each roughly -2..2, independent of how loud the master is. Per band:
     * its share of the slice, how much of it is in the stereo sides, how fast mid and side rose
     * over ~23 ms, how loud it is against the last few seconds, and the same share and rise for
     * the centre of the stereo image alone (where lead vocals sit); then the flux measures.
     */
    val features = FloatArray(FEATURES)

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
        val sideLag = sideHistory[historyHead]
        for (k in 1 until half) sideNow[k] = max(FLOOR_DB, 10f * log10(powSide[k] + 1e-12f))
        val noteFlux = tonalRise(logNow, lag, notes, PEAK_REACH) / NOTE_FLUX_SCALE
        val sideNoteFlux = tonalRise(sideNow, sideLag, sideNotes, PEAK_REACH) / NOTE_FLUX_SCALE
        val bassNoteFlux = tonalRise(logNow, lag, bassNotes, 2) / BASS_FLUX_SCALE
        val loudDb = db(sum(powMid, all))
        val lowFlux = flux(low, lag)
        val highFlux = flux(high, lag)
        val airFlux = flux(air, lag)
        val vocalDb = vocal()
        fillFeatures(loudDb, lowFlux, highFlux, airFlux, voiceFlux, noteFlux, sideNoteFlux, bassNoteFlux, vocalDb)
        val frame = SpectralFrame(
            lowFlux = lowFlux,
            highFlux = highFlux,
            lowDb = db(sum(powMid, low)),
            highDb = db(sum(powMid, high)),
            vocalDb = vocalDb,
            voiceFlux = voiceFlux,
            voiceDb = db(centrePow),
            airFlux = airFlux,
            noteFlux = noteFlux,
            sideNoteFlux = sideNoteFlux,
            bassNoteFlux = bassNoteFlux,
            loudDb = loudDb,
            bass = kotlin.math.sqrt(sum(powMid, bassBand)),
            mid = kotlin.math.sqrt(sum(powMid, midBand)),
            treble = kotlin.math.sqrt(sum(powMid, trebleBand)),
        )
        logNow.copyInto(lag)
        centreNow.copyInto(centreLag)
        sideNow.copyInto(sideLag)
        historyHead = (historyHead + 1) % LAG
        return frame
    }

    private fun fillFeatures(
        loudDb: Float, lowFlux: Float, highFlux: Float, airFlux: Float, voiceFlux: Float,
        noteFlux: Float, sideNoteFlux: Float, bassNoteFlux: Float, vocalDb: Float,
    ) {
        val midLag = bandMidHistory[historyHead]
        val sideLag = bandSideHistory[historyHead]
        val centreLag = bandCentreHistory[historyHead]
        for (b in 0 until BANDS) {
            bandMid[b] = db(sum(powMid, bands[b]))
            bandSide[b] = db(sum(powSide, bands[b]))
            var c = 0f
            for (k in bands[b]) c += max(0f, powMid[k] - powSide[k])
            bandCentre[b] = db(c)
        }
        if (!averaged) { bandMid.copyInto(bandAvg); loudAvg = loudDb; averaged = true }
        val f = features
        for (b in 0 until BANDS) {
            f[b] = ((bandMid[b] - loudDb) / 20f).coerceIn(-3f, 0.5f)
            f[BANDS + b] = ((bandSide[b] - bandMid[b]) / 20f).coerceIn(-2f, 0.5f)
            f[2 * BANDS + b] = ((bandMid[b] - midLag[b]) / 20f).coerceIn(-1f, 1.5f)
            f[3 * BANDS + b] = ((bandSide[b] - sideLag[b]) / 20f).coerceIn(-1f, 1.5f)
            f[4 * BANDS + b] = ((bandMid[b] - bandAvg[b]) / 20f).coerceIn(-2f, 2f)
            f[5 * BANDS + b] = ((bandCentre[b] - loudDb) / 20f).coerceIn(-3f, 0.5f)
            f[6 * BANDS + b] = ((bandCentre[b] - centreLag[b]) / 20f).coerceIn(-1f, 1.5f)
            bandAvg[b] += AVG_RATE * (bandMid[b] - bandAvg[b])
        }
        loudAvg += AVG_RATE * (loudDb - loudAvg)
        val o = 7 * BANDS
        f[o] = (lowFlux / 10f).coerceAtMost(3f)
        f[o + 1] = (highFlux / 10f).coerceAtMost(3f)
        f[o + 2] = (airFlux / 10f).coerceAtMost(3f)
        f[o + 3] = voiceFlux.coerceAtMost(3f)
        f[o + 4] = noteFlux.coerceAtMost(3f)
        f[o + 5] = sideNoteFlux.coerceAtMost(3f)
        f[o + 6] = bassNoteFlux.coerceAtMost(3f)
        f[o + 7] = (vocalDb / 20f).coerceIn(-2f, 1f)
        f[o + 8] = ((loudDb - loudAvg) / 20f).coerceIn(-2f, 2f)
        f[o + 9] = ((loudDb + 40f) / 20f).coerceIn(-3f, 2f)
        bandMid.copyInto(midLag)
        bandSide.copyInto(sideLag)
        bandCentre.copyInto(centreLag)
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

    /** Rises of the tonal peaks of [now] within [band] against [lag], past ordinary wobble. */
    private fun tonalRise(now: FloatArray, lag: FloatArray, band: IntRange, reach: Int): Float {
        var s = 0f
        for (k in band) if (isPeak(now, k, reach)) s += max(0f, now[k] - lag[k] - NOISE_RISE_DB)
        return s
    }

    private fun isPeak(a: FloatArray, k: Int, reach: Int): Boolean {
        val v = a[k]
        if (k < 1 || k >= half - 1 || v < a[k - 1] || v < a[k + 1]) return false
        var sum = 0f
        var n = 0
        for (d in 2..reach) {
            if (k - d >= 1) { sum += a[k - d]; n++ }
            if (k + d < half) { sum += a[k + d]; n++ }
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
        private const val NOTE_FLUX_SCALE = 20f
        const val BANDS = 20
        const val FEATURES = 7 * BANDS + 10
        /** Per hop: band averages follow the last ~3 s. */
        private const val AVG_RATE = 0.004f
        private const val BASS_FLUX_SCALE = 5f
    }
}
