package com.lyrenne.android.glyph

import com.lyrenne.android.audio.SILENT_DB
import com.lyrenne.android.audio.SpectralFrame
import kotlin.math.max
import kotlin.math.sqrt

/**
 * The Glyph lights as a drummer and a singer. Every phone's zones are grouped into three: two
 * **beat** zones and one **vocal** zone, so the show reads the same for rap, pop, rock or a string
 * quartet.
 *
 * - **Kick zone**: low punches (kick, 808, bass stabs), found by spectral flux in 40 to 150 Hz.
 * - **Hit zone**: snare, clap and hat transients, flux in 1.5 to 12 kHz.
 * - **Vocal zone**: lit while someone sings, released when they stop.
 *
 * Only the punchiest hits fire: a hit must beat its band's recent average by a wide margin
 * ([OnsetDetector]), the music must be near the loudest it has been lately (quiet verses and
 * intros leave the beat zones dark), and each band has a refractory time so a dense mix cannot
 * strobe. A hit is a click: full brightness, then gone in about 150 ms. A low note that keeps
 * ringing at the level it was struck holds its zone, dimmer, until it fades.
 *
 * **Never all three at once**: the two beat zones take turns (a new hit hands the light over), so
 * at most one beat zone and the vocal zone are ever lit together.
 *
 * Pure: frames and a clock come in, brightness per segment comes out, so it is unit tested.
 */
class GlyphKeys(private val zones: Int) {
    /** Segment indexes of the kick, hit and vocal zones on this phone, from its zone count. */
    val keys: Zones = zonesFor(zones)

    private val low = OnsetDetector(k = 2.5f, minFlux = 4f, refractoryMs = 220)
    private val high = OnsetDetector(k = 3.0f, minFlux = 3f, refractoryMs = 160)
    private val voice = VoiceDetector()

    private var loudPeak = START_PEAK_DB
    private var lastMs = Long.MIN_VALUE
    private var lastFlash = Long.MIN_VALUE / 2

    private var beat = NONE
    private var struckAt = 0L
    private var struckDb = SILENT_DB
    private var canSustain = false
    private var beatLevel = 0f
    private var prevLowDb = SILENT_DB

    /** A new song: forget how loud the last one was, so its quiet start is judged on its own. */
    fun reset() {
        loudPeak = START_PEAK_DB
        low.clear(); high.clear(); voice.clear()
        beat = NONE; beatLevel = 0f
    }

    /**
     * One light frame. [frame] is everything heard since the previous call (null when nothing
     * played); [nowMs] is any monotonic clock. Returns 0..4095 per segment.
     */
    fun step(frame: SpectralFrame?, nowMs: Long): IntArray {
        val dt = if (lastMs == Long.MIN_VALUE) 0L else (nowMs - lastMs).coerceIn(0, 1000)
        lastMs = nowMs
        val f = frame ?: SpectralFrame()

        // How loud the song has been lately: jumps up at once, sinks slowly
        loudPeak = if (f.loudDb > loudPeak) f.loudDb else loudPeak - PEAK_DECAY_DB_PER_S * dt / 1000f
        val loudEnough = frame != null && f.loudDb >= max(ABSOLUTE_GATE_DB, loudPeak - RELATIVE_GATE_DB)

        val lowHit = if (frame != null) low.offer(f.lowFlux, nowMs, loudEnough) else 0f
        val highHit = if (frame != null) high.offer(f.highFlux, nowMs, loudEnough) else 0f
        val flashReady = nowMs - lastFlash >= MIN_FLASH_GAP_MS
        val struck = when {
            !flashReady -> NONE
            lowHit > 0f && lowHit >= highHit -> KICK
            highHit > 0f -> HIT
            lowHit > 0f -> KICK
            else -> NONE
        }
        if (struck != NONE) {
            beat = struck
            struckAt = nowMs
            struckDb = if (struck == KICK) f.lowDb else f.highDb
            // Only a hit that lifted the band can ring on: a steady wall of bass that merely
            // carries a transient is not a held note, and holding it would light the zone for good
            canSustain = struck == KICK && f.lowDb >= prevLowDb + SUSTAIN_RISE_DB
            beatLevel = 1f
            lastFlash = nowMs
        } else if (beat != NONE) {
            val held = nowMs - struckAt
            beatLevel = when {
                held < HOLD_MS -> 1f
                // A low note still ringing near the level it was struck at: an 808, a held bass
                canSustain && held < SUSTAIN_MAX_MS && f.lowDb >= struckDb - SUSTAIN_DROP_DB -> SUSTAIN_LEVEL
                else -> beatLevel * RELEASE_PER_FRAME
            }
            if (beatLevel < 0.05f) { beat = NONE; beatLevel = 0f }
        }

        prevLowDb = f.lowDb
        val voiceLevel = voice.step(if (frame != null) f.vocalDb else null, f.loudDb, dt)

        val out = IntArray(zones)
        if (beat != NONE) {
            val v = (beatLevel * 4095).toInt()
            (if (beat == KICK) keys.kick else keys.hit).forEach { out[it] = v }
        }
        if (voiceLevel > 0f) {
            val v = (voiceLevel * 4095).toInt()
            keys.voice.forEach { out[it] = max(out[it], v) }
        }
        return out
    }

    data class Zones(val kick: IntRange, val hit: IntRange, val voice: IntRange) {
        val all get() = listOf(kick, hit, voice)
    }

    companion object {
        private const val NONE = -1
        private const val KICK = 0
        private const val HIT = 1

        const val HOLD_MS = 30L
        const val RELEASE_PER_FRAME = 0.4f    // per ~33 ms frame: dark about 130 ms after a hit
        const val SUSTAIN_LEVEL = 0.55f
        const val SUSTAIN_DROP_DB = 3f
        const val SUSTAIN_RISE_DB = 6f
        const val SUSTAIN_MAX_MS = 1500L
        /** No two flashes closer than this, whichever zones: the anti-strobe floor. */
        const val MIN_FLASH_GAP_MS = 100L

        /** A typical modern master's loudness; a new song starts judged against it. */
        const val START_PEAK_DB = -14f
        const val PEAK_DECAY_DB_PER_S = 0.4f
        /** Beats fire only within this much of the loudest the song has been lately... */
        const val RELATIVE_GATE_DB = 9f
        /** ...and never below this, whatever the song. */
        const val ABSOLUTE_GATE_DB = -36f

        /**
         * Which segments are which zone, from the GDK's channel maps. The rule on every phone:
         * the **biggest** zone takes the kick (the punchiest moment gets the most light), the
         * **middle** one the voice (it may stay lit for a whole verse, so it should not be the
         * brightest thing on the back), the **smallest** the snare and hats (the busiest part of a
         * beat on the least light). Phones not listed are split in thirds.
         */
        fun zonesFor(zones: Int): Zones = when (zones) {
            // Phone (1): C ring around the coil (2..5) kick; D strip and its E dot at the bottom
            // (6..14) voice, a long thin line that suits a steady glow; A camera and B slash hits
            15 -> Zones(kick = 2..5, hit = 0..1, voice = 6..14)
            // Phone (2): C arcs (3..23) kick, D strip and E dot (24..32) voice, A and B (0..2) hits
            33 -> Zones(kick = 3..23, hit = 0..2, voice = 24..32)
            // Phone (2a): the long C strip (0..23) kick, A (25) voice, B (24) hits
            26 -> Zones(kick = 0..23, hit = 24..24, voice = 25..25)
            // Phone (3a) and (3a) Pro: long C (0..19) kick, A (20..30) voice, short B (31..35) hits
            36 -> Zones(kick = 0..19, hit = 31..35, voice = 20..30)
            else -> {
                val a = (zones / 3).coerceAtLeast(1)
                val b = (zones * 2 / 3).coerceAtLeast(a + 1)
                Zones(kick = 0 until a, voice = a until b, hit = b until zones.coerceAtLeast(b + 1))
            }
        }
    }
}

/**
 * Onsets in one band from its spectral flux, one value per light frame. A frame is an onset when
 * its flux clears an adaptive threshold (the last ~1.5 s of flux: mean plus [k] standard
 * deviations, at least [RATIO] times the mean, at least [minFlux] dB) and the band has rested for
 * [refractoryMs]. Returns how far above the recent spread the hit was (0 when it is not one), so
 * two bands striking together can be ranked.
 */
class OnsetDetector(private val k: Float, private val minFlux: Float, private val refractoryMs: Long) {
    private val history = FloatArray(45)
    private var count = 0
    private var head = 0
    private var last = Long.MIN_VALUE / 2

    fun clear() { count = 0; head = 0 }

    fun offer(flux: Float, nowMs: Long, gateOpen: Boolean): Float {
        var mean = 0f
        var spread = 0f
        if (count > 0) {
            for (i in 0 until count) mean += history[i]
            mean /= count
            for (i in 0 until count) spread += (history[i] - mean) * (history[i] - mean)
            spread = sqrt(spread / count)
        }
        history[head] = flux
        head = (head + 1) % history.size
        if (count < history.size) count++

        val threshold = max(max(mean + k * spread, mean * RATIO), minFlux)
        if (!gateOpen || flux < threshold || nowMs - last < refractoryMs) return 0f
        last = nowMs
        return (flux - mean) / max(spread, 0.5f)
    }

    companion object { const val RATIO = 1.8f }
}

/**
 * Is someone singing? Follows [SpectralFrame.vocalDb] (centre-panned voice band against the rest)
 * against the song's own instrumental level: a floor that drops quickly whenever the voice band
 * thins out (between lines, in a breath) and climbs very slowly, so it settles on what the music
 * sounds like without a voice. Singing is the measure standing well above that floor for a moment;
 * it ends once it has sat back near the floor a little longer than a breath between words, so
 * fast rap reads as one held light rather than a flicker. Relative, so loud and quiet masters and
 * every genre are judged the same way.
 */
class VoiceDetector {
    private var smooth = Float.NaN
    private var floor = Float.NaN
    private var aboveMs = 0L
    private var belowMs = 0L
    private var singing = false
    private var level = 0f

    fun clear() { smooth = Float.NaN; floor = Float.NaN; aboveMs = 0; belowMs = 0; singing = false; level = 0f }

    /** Brightness 0..1 for the vocal zone. [vocalDb] null means nothing played this frame. */
    fun step(vocalDb: Float?, loudDb: Float, dtMs: Long): Float {
        if (vocalDb == null || loudDb < SILENCE_DB) {
            singing = false; aboveMs = 0
            level *= FADE_OUT
            return level.takeIf { it > 0.03f } ?: 0f.also { level = 0f }
        }
        smooth = if (smooth.isNaN()) vocalDb else smooth + SMOOTHING * (vocalDb - smooth)
        floor = when {
            floor.isNaN() -> smooth - 2f
            smooth < floor -> floor + FLOOR_DOWN * (smooth - floor)
            else -> floor + FLOOR_UP * (smooth - floor)
        }
        val presence = smooth - floor
        if (presence >= ON_DB && smooth >= MIN_VOCAL_DB) { aboveMs += dtMs; belowMs = 0 }
        else if (presence < OFF_DB) { belowMs += dtMs; aboveMs = 0 }
        if (!singing && aboveMs >= ON_AFTER_MS) singing = true
        if (singing && belowMs >= OFF_AFTER_MS) singing = false

        val target = if (singing) 0.5f + 0.3f * ((presence - ON_DB) / 8f).coerceIn(0f, 1f) else 0f
        level = if (target > level) level + (target - level) * FADE_IN else level * FADE_OUT
        if (!singing && level < 0.03f) level = 0f
        return level
    }

    companion object {
        const val SMOOTHING = 0.3f
        const val FLOOR_DOWN = 0.08f   // per frame: settles within a breath
        const val FLOOR_UP = 0.0007f   // per frame: about 48 s, longer than any verse
        const val ON_DB = 6f
        const val OFF_DB = 3.5f
        /** The centre voice band must carry at least this much against the rest at all. */
        const val MIN_VOCAL_DB = -15f
        const val SILENCE_DB = -50f
        const val ON_AFTER_MS = 200L
        const val OFF_AFTER_MS = 350L
        const val FADE_IN = 0.4f
        const val FADE_OUT = 0.6f
    }
}
