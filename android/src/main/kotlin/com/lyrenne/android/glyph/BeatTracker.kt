package com.lyrenne.android.glyph

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * The song's beat, followed live, for the beat light. Not "a drum was hit": the pulse a listener
 * taps a foot to, which a song with no drums has too (strummed chords, a bass line, a piano).
 *
 * **Tempo**: the last [WINDOW_MS] of accents (attacks, weighted towards low punch) on a 10 ms
 * grid, autocorrelated, and that averaged over the last several estimates so one odd bar cannot
 * swing it. A comb picks the period: the real beat also repeats at 2, 3 and 4 periods, where a
 * syncopated or triplet feel (2:3 or 3:4 of the beat) does not; a half period counts a little,
 * and a broad preference around 120 bpm settles octaves. Offline, the same method put every
 * reference song on its published tempo (songbpm, Shazam, Tunebat) or its half.
 *
 * **Phase**: which instants are the beat, not the off-beat. Drums hit both (a kick on the beat,
 * hats and snares between), so the first hit heard is no guide. The accents are folded over the
 * period and the light follows the phase where they pile up most; a different phase has to win
 * twice in a row to take over.
 *
 * **Firing**: an attack starting close to the expected beat is the beat, and the light fires with
 * it and nudges the expectation towards it. With no attack there the beat still fires on time
 * while the pulse is clear ([confidence]), which carries the light through a bar where the drums
 * drop out. When the song has no steady pulse (a free intro, ambient), only strong drum hits fire.
 *
 * Pure: times and strengths in, beats out; media milliseconds, so playback speed does not matter.
 */
class BeatTracker {
    private val grid = FloatArray((WINDOW_MS / GRID_MS).toInt())
    private var gridEnd = Long.MIN_VALUE   // first grid slot after the newest
    private var lastTempoAt = Long.MIN_VALUE / 2
    private var averaged = false

    /** Beat period in ms, 0 while unknown. */
    var periodMs = 0.0
        private set
    /** How clearly the music pulses at [periodMs]: about 1 is noise, above [CONFIDENT] a clear beat. */
    var confidence = 0.0
        private set
    private var expected = Long.MIN_VALUE
    private var firedForExpected = false
    private var phaseVotes = 0
    private var switchVotes = 0
    private var lastFire = Long.MIN_VALUE / 2
    private var prevAttack = 0f

    val bpm get() = if (periodMs > 0) 60_000 / periodMs else 0.0

    fun reset() {
        grid.fill(0f); gridEnd = Long.MIN_VALUE; periodMs = 0.0; confidence = 0.0; averaged = false
        expected = Long.MIN_VALUE; firedForExpected = false; phaseVotes = 0; switchVotes = 0
        prevAttack = 0f; lastTempoAt = Long.MIN_VALUE / 2; lastFire = Long.MIN_VALUE / 2
    }

    /**
     * One light frame at media time [tMs]: [attack] is the strongest attack heard in it (0..1),
     * [accent] the same weighted by how hard it punches, [drum] the strongest drum hit. True when
     * the beat light should fire now.
     */
    fun step(tMs: Long, attack: Float, accent: Float, drum: Float): Boolean {
        // A seek, a new song or a long stall: start over rather than mix two timelines
        val slot = Math.floorDiv(tMs, GRID_MS)
        if (gridEnd != Long.MIN_VALUE && (slot < gridEnd - 2 || slot > gridEnd + 2_000 / GRID_MS)) reset()
        record(slot, accent)
        if (tMs - lastTempoAt >= TEMPO_EVERY_MS) { lastTempoAt = tMs; estimate(tMs) }

        // An attack starts: crossing the bar, or a sharp jump on top of an earlier one
        val onset = attack >= ATTACK_MIN && (prevAttack < ATTACK_MIN || attack - prevAttack >= ATTACK_JUMP)
        prevAttack = attack

        if (periodMs <= 0 || confidence < CONFIDENT || expected == Long.MIN_VALUE) {
            // No steady pulse: strong drum hits only
            return (drum >= DRUM_ALONE && onset && tMs - lastFire >= FALLBACK_GAP_MS).also { if (it) lastFire = tMs }
        }
        val period = periodMs
        val tol = period * PHASE_TOLERANCE
        if (onset && abs(tMs - expected) <= tol) {
            // The beat landed: fire with it (unless it already fired on time) and lean towards it
            val fireNow = !firedForExpected
            expected += ((tMs - expected) * PHASE_PULL).roundToLong() + period.roundToLong()
            firedForExpected = false
            return if (fireNow) fire(tMs) else false
        }
        if (!firedForExpected && tMs >= expected) {
            // Nothing struck yet: the beat is due, fire on time; a late attack may still adjust it
            firedForExpected = true
            return fire(tMs)
        }
        if (tMs > expected + tol) {
            expected += period.roundToLong()
            firedForExpected = false
        }
        return false
    }

    private fun fire(tMs: Long): Boolean {
        if (tMs - lastFire < (periodMs * MIN_GAP_SHARE).toLong()) return false
        lastFire = tMs
        return true
    }

    private fun record(slot: Long, accent: Float) {
        if (gridEnd == Long.MIN_VALUE) gridEnd = slot
        while (gridEnd <= slot) { grid[Math.floorMod(gridEnd, grid.size.toLong()).toInt()] = 0f; gridEnd++ }
        val i = Math.floorMod(slot, grid.size.toLong()).toInt()
        grid[i] = max(grid[i], accent)
    }

    private val env = DoubleArray(grid.size)
    private val ac = DoubleArray(MAX_LAG + 2)
    private val acAvg = DoubleArray(MAX_LAG + 2)

    private fun estimate(nowMs: Long) {
        // Oldest first, lightly smoothed (an attack lands on one 10 ms slot of three), mean removed
        val n = grid.size
        val start = gridEnd - n
        var mean = 0.0
        for (k in 0 until n) {
            val c = grid[Math.floorMod(start + k, n.toLong()).toInt()].toDouble()
            env[k] = c
            mean += c
        }
        mean /= n
        if (mean < SILENT_MEAN) { confidence = 0.0; return }
        val smooth = DoubleArray(n) { k -> env[k] + 0.5 * ((if (k > 0) env[k - 1] else 0.0) + (if (k < n - 1) env[k + 1] else 0.0)) }
        val e = DoubleArray(n) { smooth[it] - 2 * mean }
        for (lag in 0..MAX_LAG + 1) {
            var s = 0.0
            for (k in 0 until n - lag) s += e[k] * e[k + lag]
            ac[lag] = s / n
            acAvg[lag] = if (averaged) acAvg[lag] * (1 - AC_RATE) + ac[lag] * AC_RATE else ac[lag]
        }
        averaged = true
        fun acf(a: DoubleArray, lag: Double): Double {
            if (lag >= MAX_LAG + 1) return 0.0
            val i = lag.toInt()
            val f = lag - i
            return a[i] * (1 - f) + a[i + 1] * f
        }
        fun score(lag: Double): Double {
            val comb = (acf(acAvg, lag) + acf(acAvg, 2 * lag) + acf(acAvg, 3 * lag) + acf(acAvg, 4 * lag)) / 4 + 0.5 * acf(acAvg, lag / 2)
            val bpm = 60_000.0 / (lag * GRID_MS)
            return comb * exp(-0.5 * (ln(bpm / 120.0) / ln(2.0)).let { it * it })
        }
        var best = -Double.MAX_VALUE
        var bestPeriod = 0.0
        var bpm = MIN_BPM
        while (bpm <= MAX_BPM) {
            val lag = 60_000.0 / bpm / GRID_MS
            val s = score(lag)
            if (s > best) { best = s; bestPeriod = lag * GRID_MS }
            bpm += 0.5
        }
        // A tempo followed keeps the light until another clearly beats it, several times running:
        // related tempos (3:2, 4:3) score close, and flipping between them is worse than either
        if (periodMs > 0 && abs(bestPeriod - periodMs) / periodMs > 0.03) {
            val held = score(periodMs / GRID_MS)
            if (held > 0 && best < held * SWITCH_MARGIN) { bestPeriod = periodMs; switchVotes = 0 }
            else if (++switchVotes < SWITCH_VOTES) bestPeriod = periodMs
            else switchVotes = 0
        } else switchVotes = 0
        var spread = 0.0
        for (lag in MIN_LAG..MAX_LAG) spread += abs(acAvg[lag])
        spread /= (MAX_LAG - MIN_LAG + 1)
        confidence = if (spread > 0) acf(acAvg, bestPeriod / GRID_MS) / spread else 0.0
        if (periodMs == 0.0 || abs(bestPeriod - periodMs) / periodMs > 0.03) {
            periodMs = bestPeriod
            expected = Long.MIN_VALUE
        } else periodMs = periodMs * 0.8 + bestPeriod * 0.2

        // Phase: where, within a period, the accents pile up
        val p = periodMs / GRID_MS
        val bins = ceil(p).toInt()
        val fold = DoubleArray(bins)
        for (phi in 0 until bins) {
            var s = 0.0
            var m = 0
            while (true) {
                val k = n - 1 - phi - (m * p).roundToLong().toInt()
                if (k < 0) break
                s += smooth[k]
                m++
            }
            fold[phi] = s
        }
        var bestPhi = 0
        var bestFold = -1.0
        for (phi in 0 until bins) {
            val s = fold[phi] + 0.5 * (fold[(phi + 1) % bins] + fold[(phi - 1 + bins) % bins])
            if (s > bestFold) { bestFold = s; bestPhi = phi }
        }
        val lastBeat = (gridEnd - 1 - bestPhi) * GRID_MS
        val next = lastBeat + (ceil((nowMs - lastBeat) / periodMs) * periodMs).roundToLong()
        if (expected == Long.MIN_VALUE) {
            expected = next; firedForExpected = false; phaseVotes = 0
            return
        }
        // How far the folded phase is from the one followed, within half a period either way
        var diff = (next - expected).toDouble() % periodMs
        if (diff > periodMs / 2) diff -= periodMs
        if (diff < -periodMs / 2) diff += periodMs
        if (abs(diff) > periodMs * PHASE_TOLERANCE) {
            if (++phaseVotes >= 2) {
                expected += diff.roundToLong()
                if (expected < nowMs) expected += periodMs.roundToLong()
                firedForExpected = false
                phaseVotes = 0
            }
        } else phaseVotes = 0
    }

    companion object {
        const val GRID_MS = 10L
        /**
         * Average accent per slot under which the window counts as silence. GlyphKeys feeds the
         * accent's rise, sparse impulses, so a clear strum every 600 ms averages about 0.004.
         */
        const val SILENT_MEAN = 0.001
        const val WINDOW_MS = 8_000L
        const val TEMPO_EVERY_MS = 500L
        const val MIN_BPM = 60.0
        const val MAX_BPM = 200.0
        /** Each estimate's share of the averaged autocorrelation: about the last 10 estimates (5 s) count. */
        private const val AC_RATE = 0.1
        /** A new tempo must score this much above the one followed, [SWITCH_VOTES] estimates running. */
        private const val SWITCH_MARGIN = 1.0
        private const val SWITCH_VOTES = 2
        private const val MIN_LAG = 25   // 250 ms
        private const val MAX_LAG = 400  // 4 s: four periods at 60 bpm
        /** Pulse clarity needed to keep firing on time through beats with no attack. */
        const val CONFIDENT = 2.0
        /** An attack this close to the expected beat (share of a period) is the beat. */
        const val PHASE_TOLERANCE = 0.2
        /** How far a landed beat moves the next expectation towards itself. */
        const val PHASE_PULL = 0.3
        /** The light never fires twice within this share of a period. */
        const val MIN_GAP_SHARE = 0.6
        const val ATTACK_MIN = 0.35f
        const val ATTACK_JUMP = 0.3f
        const val DRUM_ALONE = 0.7f
        const val FALLBACK_GAP_MS = 250L
    }
}
