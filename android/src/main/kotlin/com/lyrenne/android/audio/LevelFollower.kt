package com.lyrenne.android.audio

import kotlin.math.abs

/**
 * Turns raw peaks into something worth looking at. Modern masters sit near full scale all the time,
 * so a peak on its own is a flat line; this measures it against the song's own recent average and
 * how much it usually swings. Rises quickly and falls slowly, so it swells instead of flickering.
 * Pure; one [step] per ~33 ms. Twin of the desktop's (`playback/MusicLevel.kt`).
 */
class LevelFollower {
    private var average = -1f
    private var swing = 0.05f
    private var out = 0f

    fun step(peak: Float): Float {
        val p = peak.coerceIn(0f, 1f)
        val target = if (p < SILENCE) 0f else {
            if (average < 0f) average = p
            average += 0.02f * (p - average)
            swing += 0.02f * (abs(p - average) - swing)
            (0.5f + (p - average) / (4f * swing.coerceAtLeast(average * 0.04f))).coerceIn(0f, 1f)
        }
        out += (if (target > out) 0.45f else 0.10f) * (target - out)
        return out
    }

    private companion object {
        const val SILENCE = 0.002f
    }
}

/**
 * Peaks of the decoded audio, one per [BLOCK_MS], each filed under the media time it plays at, and
 * [LevelFollower] run over them as they reach the speaker. Written by the playback thread, read by
 * the screen. Looks at one sample in four of one channel: a few thousand compares a second.
 */
class LoudnessTrack {
    private val times = LongArray(SLOTS) { NONE }
    private val peaks = FloatArray(SLOTS)
    private var head = 0
    private var peak = 0f
    private var filled = 0
    private var follower = LevelFollower()
    private var heardUs = NONE
    private var level = 0f

    /** Files [frames] frames read through [sample], the first of them due at [ptsUs]. */
    fun push(ptsUs: Long, frames: Int, sampleRate: Int, sample: (Int) -> Float) {
        val block = (sampleRate * BLOCK_MS / 1000).coerceAtLeast(1)
        var i = 0
        while (i < frames) {
            peak = maxOf(peak, abs(sample(i)))
            filled += STRIDE
            i += STRIDE
            if (filled >= block) {
                synchronized(this) {
                    times[head] = ptsUs + i * 1_000_000L / sampleRate
                    peaks[head] = peak
                    head = (head + 1) % SLOTS
                }
                peak = 0f
                filled = 0
            }
        }
    }

    /** The level at media time [nowUs], or null when nothing is known about the moment just heard. */
    @Synchronized
    fun at(nowUs: Long): Float? {
        var newest = NONE
        for (k in 0 until SLOTS) {
            val j = (head + k) % SLOTS   // oldest first
            val t = times[j]
            if (t == NONE || t > nowUs) continue
            if (heardUs == NONE || t > heardUs) { level = follower.step(peaks[j]); heardUs = t }
            newest = maxOf(newest, t)
        }
        return level.takeIf { newest != NONE && nowUs - newest < STALE_US }
    }

    /** A seek or a new stream: what was filed will never play. The song's average is kept. */
    @Synchronized
    fun clear() {
        times.fill(NONE)
        heardUs = NONE
        peak = 0f
        filled = 0
    }

    companion object {
        const val BLOCK_MS = 33
        const val STRIDE = 4
        private const val SLOTS = 384   // about 12 s, more than any sink buffers ahead
        private const val NONE = Long.MIN_VALUE
        private const val STALE_US = 500_000L
    }
}
