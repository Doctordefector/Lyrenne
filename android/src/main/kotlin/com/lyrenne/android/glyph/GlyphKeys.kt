package com.lyrenne.android.glyph

import com.lyrenne.android.audio.Levels

/**
 * The Glyph strips played like keys, not lit like a meter. Each phone's zones are grouped into
 * three "keys": bass, mids, highs. A hit in a band strikes its key: full brightness, then a quick
 * release (about 150 ms). **Only one key is ever down**: a new hit hands the light over at once,
 * so a fast passage reads as click, release, click, a run across the keys, never a wash of all
 * three. A note that keeps ringing holds its key down, dimmer, until it fades.
 *
 * Pure: levels and a clock come in, brightness per segment comes out, so it is unit tested.
 */
class GlyphKeys(private val zones: Int) {
    /** Segment indexes for the bass, mid and high keys on this phone, from its zone count. */
    val keys: List<IntRange> = keysFor(zones)

    private val previous = FloatArray(3)
    private val lastStrike = LongArray(3) { Long.MIN_VALUE / 2 }
    private var active = -1
    private var struckAt = 0L
    private var peak = 0f
    private var brightness = 0f

    /** One frame. [nowMs] is any monotonic clock. Returns 0..4095 per segment. */
    fun step(levels: Levels, nowMs: Long): IntArray {
        val bands = floatArrayOf(maxOf(levels.bass, levels.beat), levels.mid, levels.treble)
        // A strike is a band jumping up, not a band being loud: the rise since the last frame
        var strike = -1
        var best = 0f
        for (b in 0..2) {
            val rise = bands[b] - previous[b]
            val ready = nowMs - lastStrike[b] >= REFRACTORY_MS
            if (ready && bands[b] >= STRIKE_LEVEL && rise >= STRIKE_RISE && rise > best) {
                best = rise
                strike = b
            }
            previous[b] = bands[b]
        }
        if (strike >= 0) {
            active = strike
            struckAt = nowMs
            peak = bands[strike]
            lastStrike[strike] = nowMs
            brightness = 1f
        } else if (active >= 0) {
            val held = nowMs - struckAt
            val level = bands[active]
            brightness = when {
                held < HOLD_MS -> 1f
                // A long note: still ringing near its peak after the click, so the key stays down
                level >= SUSTAIN_LEVEL && level >= peak * 0.75f -> SUSTAIN_BRIGHTNESS
                else -> brightness * RELEASE
            }
            if (brightness < 0.05f) { active = -1; brightness = 0f }
        }
        val out = IntArray(zones)
        if (active >= 0) {
            val v = (brightness * 4095).toInt()
            keys[active].forEach { out[it] = v }
        }
        return out
    }

    companion object {
        const val STRIKE_LEVEL = 0.35f
        const val STRIKE_RISE = 0.18f
        const val REFRACTORY_MS = 110L
        const val HOLD_MS = 60L
        const val RELEASE = 0.5f            // per 33 ms frame: gone about 150 ms after the hold
        const val SUSTAIN_LEVEL = 0.7f
        const val SUSTAIN_BRIGHTNESS = 0.6f

        /**
         * Bass gets the biggest zone, highs the smallest, from the GDK's channel maps. Phones with
         * one short strip are split in thirds.
         */
        fun keysFor(zones: Int): List<IntRange> = when (zones) {
            15 -> listOf(2..5, 0..1, 6..14)        // Phone (1): C ring, A+B, E+D strip
            33 -> listOf(3..23, 0..2, 24..32)      // Phone (2): C arcs, A+B, E+D strip
            26 -> listOf(0..23, 24..24, 25..25)    // Phone (2a): long C, B, A
            36 -> listOf(0..19, 20..30, 31..35)    // Phone (3a): long C, A, B
            else -> {
                val a = zones / 3
                val b = zones * 2 / 3
                listOf(0 until a.coerceAtLeast(1), a.coerceAtLeast(1) until b.coerceAtLeast(2), b.coerceAtLeast(2) until zones)
            }
        }
    }
}
