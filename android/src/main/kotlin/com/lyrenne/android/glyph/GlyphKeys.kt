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
 * - **Vocal zone**: pulses with the words. With synced lyrics it follows them ([LyricCues]): a
 *   flash on every word (word-timed lyrics) or on the syllables inside each sung line, dark
 *   between lines. Without lyrics, each sung syllable is a sudden rise in the centre of
 *   the stereo image in the voice band's harmonic peaks, which drums do not make ([SyllableDetector]); a
 *   sung note holds it while it rings, and it goes dark in the gaps and whenever nobody sings.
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
class GlyphKeys(private val zones: Int, voiceTuning: VoiceTuning = VoiceTuning()) {
    /** Segment indexes of the kick, hit and vocal zones on this phone, from its zone count. */
    val keys: Zones = zonesFor(zones)

    private val low = OnsetDetector(k = 2.5f, minFlux = 4f, refractoryMs = 220)
    private val high = OnsetDetector(k = 3.0f, minFlux = 3f, refractoryMs = 160)
    private val voice = SyllableDetector(voiceTuning)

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
    fun step(frame: SpectralFrame?, nowMs: Long, lyrics: LyricHint = LyricHint.Unknown): IntArray {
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
        val voiceLevel = voice.step(if (frame != null) f else null, nowMs, f.loudDb >= max(ABSOLUTE_GATE_DB, loudPeak - VOICE_GATE_DB), lyrics)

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
        /** Voices are often quieter than the drums around them, so their gate is wider. */
        const val VOICE_GATE_DB = 18f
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
class OnsetDetector(private val k: Float, private val minFlux: Float, private val refractoryMs: Long, private val ratio: Float = RATIO) {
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

        val threshold = max(max(mean + k * spread, mean * ratio), minFlux)
        if (!gateOpen || flux < threshold || nowMs - last < refractoryMs) return 0f
        last = nowMs
        return (flux - mean) / max(spread, 0.5f)
    }

    companion object { const val RATIO = 1.8f }
}

/**
 * The vocal zone, syllable by syllable. A syllable is a jump in [SpectralFrame.voiceFlux]: the
 * harmonic peaks of the centre voice band rising together. Drums lift that band as noise, not as
 * peaks, so they barely register. A struck syllable lights the zone at once; it stays lit while
 * the note it started keeps ringing near the level it was struck at (a held word), and fades in
 * about 100 ms when it stops, so the light follows the words instead of sitting on.
 *
 * Synced lyrics take precedence ([LyricHint]): between lines the zone stays dark whatever the
 * audio does; word-timed lyrics flash it on each word and hold it through the word; inside a
 * line-timed line the audio finds the syllables. Scored on real songs against UVR vocal stems
 * (GlyphEval, 2026-11-29): in clean mixes 88 to 96% of flashes land on a real vocal onset; in a
 * dense pop mix or over an accordion only about a third do, because synths and accordions fill
 * the same centred harmonics a voice does. The thresholds favour fewer flashes over random ones,
 * and word-timed lyrics are what make those songs right.
 *
 * Holding needs the syllable to have lifted the voice band. Without that rule a centred pad or
 * organ under a stray transient would hold the light for as long as it played.
 */
/** The vocal zone's onset thresholds; tuned on real songs with GlyphEval. */
data class VoiceTuning(
    val strictK: Float = 2.2f, val strictMin: Float = 1.0f, val strictRatio: Float = 2.0f,
    val lineK: Float = 2.2f, val lineMin: Float = 1.0f, val lineRatio: Float = 2.0f,
)

class SyllableDetector(t: VoiceTuning = VoiceTuning()) {
    // Without lyrics: only clear syllables. Inside a line the lyrics say is sung: a lower bar
    private val strict = OnsetDetector(k = t.strictK, minFlux = t.strictMin, refractoryMs = 110, ratio = t.strictRatio)
    private val relaxed = OnsetDetector(k = t.lineK, minFlux = t.lineMin, refractoryMs = 110, ratio = t.lineRatio)
    private var level = 0f
    private var struckAt = 0L
    private var struckDb = SILENT_DB
    private var canHold = false
    private var wordTimed = false
    private var prevVoiceDb = SILENT_DB

    fun clear() { strict.clear(); relaxed.clear(); level = 0f; canHold = false; prevVoiceDb = SILENT_DB }

    /** Brightness 0..1. [f] null means nothing played; [gateOpen] is the song's loudness gate. */
    fun step(f: SpectralFrame?, nowMs: Long, gateOpen: Boolean, lyrics: LyricHint = LyricHint.Unknown): Float {
        if (f == null) {
            level *= RELEASE
            prevVoiceDb = SILENT_DB
            return settle()
        }
        val present = f.vocalDb >= MIN_VOCAL_DB
        // Both detectors hear every frame, so their recent history is ready whichever is asked
        val strictHit = strict.offer(f.voiceFlux, nowMs, gateOpen && present && lyrics == LyricHint.Unknown)
        val inLine = lyrics is LyricHint.Singing && lyrics.inWord == null
        val relaxedHit = relaxed.offer(f.voiceFlux, nowMs, gateOpen && inLine)
        when {
            lyrics == LyricHint.Instrumental -> level *= RELEASE
            lyrics is LyricHint.Singing && lyrics.inWord != null -> {
                // Word-timed lyrics: the words themselves drive it
                if (lyrics.wordStart) strike(nowMs, f, hold = true, timed = true)
                else level = when {
                    nowMs - struckAt < FLASH_MS -> 1f
                    lyrics.inWord -> HOLD_LEVEL
                    else -> level * RELEASE
                }
            }
            // A line's own start is not flashed: line stamps are too loose to land on the word
            strictHit > 0f || relaxedHit > 0f ->
                strike(nowMs, f, hold = f.voiceDb >= prevVoiceDb + LIFT_DB, timed = false)
            level > 0f -> {
                val held = nowMs - struckAt
                level = when {
                    held < FLASH_MS -> 1f
                    canHold && held < HOLD_MAX_MS && f.voiceDb >= struckDb - HOLD_DROP_DB -> HOLD_LEVEL
                    else -> level * RELEASE
                }
            }
        }
        prevVoiceDb = f.voiceDb
        return settle()
    }

    private fun strike(nowMs: Long, f: SpectralFrame, hold: Boolean, timed: Boolean) {
        level = 1f
        struckAt = nowMs
        struckDb = f.voiceDb
        canHold = hold
        wordTimed = timed
    }

    private fun settle(): Float {
        if (level < 0.05f) level = 0f
        return level
    }

    companion object {
        /** The centre voice band must carry at least this much against the rest of the mix. */
        const val MIN_VOCAL_DB = -15f
        const val LIFT_DB = 3f
        const val FLASH_MS = 60L
        const val HOLD_LEVEL = 0.75f
        const val HOLD_DROP_DB = 4f
        const val HOLD_MAX_MS = 2500L
        const val RELEASE = 0.5f   // per ~33 ms frame: about 100 ms to dark
    }
}
