package com.lyrenne.android.glyph

import com.lyrenne.android.audio.SpectralFrame
import kotlin.math.max

/**
 * The Glyph lights as three players: every phone's zones are grouped into a **beat** light, a
 * **words** light and an **instruments** light, so the back of the phone shows what is sounding.
 *
 * - **Beat**: the song's pulse ([BeatTracker]), with or without drums. It fires on the hit when one
 *   lands on the beat, and on time when the bar has none, as long as the pulse is clear.
 * - **Words**: a flash on every word. Word-timed lyrics say exactly when ([LyricCues]); with
 *   line-timed lyrics the light only works inside sung lines and the sound classifier places the
 *   syllables in them; with no lyrics the classifier must also say someone is singing.
 * - **Instruments**: a flash on each new note or chord from anything that is not a voice or a drum:
 *   guitar, keys, synth, strings, a bass line.
 *
 * What is a voice, a drum or a note comes from [com.lyrenne.android.audio.SoundModel], a small
 * network trained on real songs split into stems; see `android/tools/glyph-eval`.
 *
 * A flash is a click: full brightness, then gone in about 130 ms. A word held while word-timed
 * lyrics say it is still being sung keeps its light on, dimmer. Each light has its own minimum
 * gap, so a busy mix cannot make it strobe.
 *
 * Pure: frames and a media clock come in, brightness per segment comes out, so it is unit tested
 * and scored offline on real songs (GlyphEval).
 */
class GlyphKeys(private val zones: Int, private val tuning: Tuning = Tuning()) {
    /** Segment indexes of the beat, words and instruments lights on this phone. */
    val keys: Zones = zonesFor(zones)

    /**
     * Thresholds on the classifier's probabilities; tuned with GlyphEval on 30 songs the model never
     * saw (tools/glyph-eval, sweepscore.py), leaning towards few wrong flashes over catching every
     * syllable: a light that blinks into an instrumental is what people notice.
     */
    data class Tuning(
        /** A voice onset inside a sung line (line-timed lyrics say someone sings). */
        val voiceInLine: Float = 0.55f,
        /** A voice onset with no lyrics: stricter, and the classifier must hear singing too. */
        val voiceAlone: Float = 0.6f,
        val sungAlone: Float = 0.6f,
        val note: Float = 0.6f,
        /**
         * Feed the tempo estimate the accent's rise since the last frame instead of its level. A
         * recurrent model holds a hit's probability up for a few frames, and those plateaus smear
         * the autocorrelation peak the tempo is read from; the rise is an impulse at each hit. Rises
         * under [RISE_FLOOR] are jitter, not hits, and would blur the pulse just the same.
         */
        val accentRise: Boolean = true,
    )

    private val beat = BeatTracker()
    private var beatLevel = 0f
    private var wordLevel = 0f
    private var noteLevel = 0f
    private var lastWord = Long.MIN_VALUE / 2
    private var lastNote = Long.MIN_VALUE / 2
    private var wordStruck = Long.MIN_VALUE / 2
    private var prevVoice = 0f
    private var prevNote = 0f
    private var prevAccent = 0f

    /** A new song: forget the old one's tempo and levels. */
    fun reset() {
        beat.reset()
        beatLevel = 0f; wordLevel = 0f; noteLevel = 0f
        prevVoice = 0f; prevNote = 0f; prevAccent = 0f
    }

    /** The tempo being followed, for logs and tests; 0 while unknown. */
    val bpm get() = beat.bpm

    /**
     * One light frame. [frame] is everything that reached the speaker since the previous call (null
     * when nothing played); [mediaMs] is the media time now (any clock that follows playback).
     * Returns 0..4095 per segment.
     */
    fun step(frame: SpectralFrame?, mediaMs: Long, lyrics: LyricHint = LyricHint.Unknown): IntArray {
        val f = frame ?: SpectralFrame()

        // Beat: the pulse, fed by every attack (a drum, or a note where there are no drums); the
        // accents that decide which instants are the beat lean on low punch (kick, bass)
        val attack = max(f.drum, f.note)
        val punch = attack * (0.4f + 0.6f * (f.lowFlux / LOW_PUNCH).coerceIn(0f, 1f))
        val accent = if (tuning.accentRise) max(0f, punch - prevAccent - RISE_FLOOR) else punch
        prevAccent = if (frame != null) punch else 0f
        val firedBeat = frame != null && beat.step(mediaMs, attack, accent, f.drum)
        beatLevel = if (firedBeat) 1f else beatLevel * RELEASE

        // Words
        when {
            lyrics == LyricHint.Instrumental -> wordLevel *= RELEASE
            lyrics is LyricHint.Singing && lyrics.inWord != null -> {
                // Word-timed lyrics: the words themselves
                if (lyrics.wordStart) strikeWord(mediaMs)
                else wordLevel = when {
                    mediaMs - wordStruck < FLASH_MS -> 1f
                    lyrics.inWord -> HOLD_LEVEL
                    else -> wordLevel * RELEASE
                }
            }
            else -> {
                val inLine = lyrics is LyricHint.Singing
                val threshold = if (inLine) tuning.voiceInLine else tuning.voiceAlone
                val singing = inLine || f.sung >= tuning.sungAlone
                if (frame != null && singing && rises(prevVoice, f.voice, threshold) && mediaMs - lastWord >= WORD_GAP_MS) strikeWord(mediaMs)
                else wordLevel = if (mediaMs - wordStruck < FLASH_MS) 1f else wordLevel * RELEASE
            }
        }
        prevVoice = f.voice

        // Instruments: a note the classifier does not put down to the voice
        if (frame != null && rises(prevNote, f.note, tuning.note) && f.note >= f.voice && mediaMs - lastNote >= NOTE_GAP_MS) {
            noteLevel = 1f
            lastNote = mediaMs
        } else noteLevel *= RELEASE
        prevNote = f.note

        beatLevel = settle(beatLevel); wordLevel = settle(wordLevel); noteLevel = settle(noteLevel)
        val out = IntArray(zones)
        fun light(range: IntRange, level: Float) {
            if (level <= 0f) return
            val v = (level * 4095).toInt()
            range.forEach { out[it] = max(out[it], v) }
        }
        light(keys.beat, beatLevel)
        light(keys.words, wordLevel)
        light(keys.notes, noteLevel)
        return out
    }

    private fun strikeWord(mediaMs: Long) {
        wordLevel = 1f
        wordStruck = mediaMs
        lastWord = mediaMs
    }

    /** Crossing [threshold] upwards: the start of a voice or a note, once per onset. */
    private fun rises(prev: Float, now: Float, threshold: Float) = now >= threshold && prev < threshold

    private fun settle(level: Float) = if (level < 0.05f) 0f else level

    data class Zones(val beat: IntRange, val words: IntRange, val notes: IntRange) {
        val all get() = listOf(beat, words, notes)
    }

    companion object {
        const val FLASH_MS = 40L
        const val HOLD_LEVEL = 0.6f
        const val RELEASE = 0.4f   // per ~33 ms frame: dark about 130 ms after a flash
        const val WORD_GAP_MS = 110L
        const val NOTE_GAP_MS = 120L
        /** Low-band flux (dB per bin) of a solid kick or bass note. */
        const val LOW_PUNCH = 8f
        /** Accent rises smaller than this are the model's jitter, not a hit. */
        const val RISE_FLOOR = 0.1f

        /**
         * Which segments are which light, from the GDK's channel maps. The **biggest** zone takes
         * the beat (the steadiest, most readable rhythm gets the most light), the **middle** one the
         * words, the **smallest** the instruments. Phones not listed are split in thirds.
         */
        fun zonesFor(zones: Int): Zones = when (zones) {
            // Phone (1): C ring around the coil (2..5) beat; D strip and its E dot at the bottom
            // (6..14) words; A camera and B slash instruments
            15 -> Zones(beat = 2..5, notes = 0..1, words = 6..14)
            // Phone (2): C arcs (3..23) beat, D strip and E dot (24..32) words, A and B (0..2) instruments
            33 -> Zones(beat = 3..23, notes = 0..2, words = 24..32)
            // Phone (2a): the long C strip (0..23) beat, A (25) words, B (24) instruments
            26 -> Zones(beat = 0..23, notes = 24..24, words = 25..25)
            // Phone (3a) and (3a) Pro: long C (0..19) beat, A (20..30) words, short B (31..35) instruments
            36 -> Zones(beat = 0..19, notes = 31..35, words = 20..30)
            else -> {
                val a = (zones / 3).coerceAtLeast(1)
                val b = (zones * 2 / 3).coerceAtLeast(a + 1)
                Zones(beat = 0 until a, words = a until b, notes = b until zones.coerceAtLeast(b + 1))
            }
        }
    }
}
