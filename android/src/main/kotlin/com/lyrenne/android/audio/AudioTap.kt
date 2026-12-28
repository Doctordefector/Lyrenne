package com.lyrenne.android.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max

/** Loudness of the music right now, each 0..1: bass, mids, treble, and a beat flash. */
data class Levels(val bass: Float = 0f, val mid: Float = 0f, val treble: Float = 0f, val beat: Float = 0f)

/**
 * Reads the decoded audio Lyrenne is about to play, so lights can move with it, and knows exactly
 * when each part of it reaches the speaker.
 *
 * It sits in front of ExoPlayer's audio sink ([wrap]). Every buffer arrives there with its media
 * time, and the sink reports which media time is audible now (it reads the AudioTrack's own
 * timestamps, so the output buffer, the phone's audio path and a Bluetooth headset's delay are
 * all in it). Each analysed slice is filed under its media time and the lights read the slices
 * whose time has come. Until 2026-12 the analysis was filed under the wall clock it arrived at
 * plus a fixed 140 ms guess, while the real lead of decoded audio over the speaker is the
 * AudioTrack buffer (250 ms and more) plus the output path, and on Bluetooth another 150 to
 * 300 ms: the lights ran ahead of the music, by a different amount on every phone and headset.
 *
 * Reading our own PCM needs no RECORD_AUDIO prompt (Android's Visualizer would) and only ever
 * hears Lyrenne. Every 512 samples the last 2048 go through [SpectralAnalyzer].
 */
@OptIn(UnstableApi::class)
object AudioTap {
    private var channels = 2
    private var encoding = C.ENCODING_PCM_16BIT
    private var sampleRate = 44100
    private var analysable = false
    private var analyzer = SpectralAnalyzer(sampleRate)
    private val midRing = FloatArray(analyzer.size)
    private val sideRing = FloatArray(analyzer.size)
    private val midFrame = FloatArray(analyzer.size)
    private val sideFrame = FloatArray(analyzer.size)
    private var ringPos = 0
    private var sinceHop = 0
    private var lastPts = Long.MIN_VALUE

    // Slow-moving averages so quiet and loud masters both use the full range of the visualizer
    private var bassAvg = 0.05f
    private var midAvg = 0.05f
    private var trebleAvg = 0.02f
    private var beat = 0f

    private class Entry(val atUs: Long, var frame: SpectralFrame, val levels: Levels)
    private val ring = arrayOfNulls<Entry>(1024)   // about 12 s of hops: more than any sink buffers ahead
    private var head = 0
    // Loaded the first time something wants the analysis, so a phone with no Glyphs never reads it
    private val sounds by lazy { SoundModel.shipped?.let { SoundStream(it) } }

    /**
     * Battery: nothing is analysed unless a reader asked within the last [WANT_NANOS] (the Glyph
     * strip or the Glyph Toy, 30 times a second while they show). Phones without Glyphs, and
     * Glyph phones with the lights off or the music paused, skip the FFT and the classifier.
     */
    @Volatile private var wantedUntil = 0L
    private var idle = true

    private fun want() { wantedUntil = System.nanoTime() + WANT_NANOS }

    // Loudness alone, for the glow behind the app: no FFT and no classifier, asked for separately
    private val loud = LoudnessTrack()
    @Volatile private var loudWantedUntil = 0L

    /** What the sink says is audible: media time [posUs] as of [atNanos]. */
    private class Clock(val posUs: Long, val atNanos: Long, val playing: Boolean, val speed: Float)
    @Volatile private var clock: Clock? = null
    @Volatile private var speed = 1f
    @Volatile private var playing = false

    /** ExoPlayer's audio sink with the tap in front of it. */
    fun wrap(sink: AudioSink): AudioSink = object : ForwardingAudioSink(sink) {
        override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
            configured(inputFormat)
            super.configure(inputFormat, specifiedBufferSize, outputChannels)
        }

        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            // The sink is handed the same buffer again until it has taken all of it: read it once
            if (presentationTimeUs != lastPts) {
                lastPts = presentationTimeUs
                if (analysable && System.nanoTime() < wantedUntil) {
                    // Back from idle: what is in the windows is old audio, start them afresh
                    if (idle) { midRing.fill(0f); sideRing.fill(0f); sinceHop = 0; sounds?.reset(); idle = false }
                    read(buffer, presentationTimeUs)
                } else idle = true
                if (analysable && System.nanoTime() < loudWantedUntil) measure(buffer, presentationTimeUs)
            }
            return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }

        override fun getCurrentPositionUs(sourceEnded: Boolean): Long =
            super.getCurrentPositionUs(sourceEnded).also { if (it != AudioSink.CURRENT_POSITION_NOT_SET) heard(it) }

        override fun play() { playing = true; super.play() }
        override fun pause() { playing = false; clock?.let { heard(it.posUs) }; super.pause() }
        override fun flush() { flushed(); super.flush() }
        override fun reset() { flushed(); super.reset() }

        override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
            speed = playbackParameters.speed
            super.setPlaybackParameters(playbackParameters)
        }
    }

    private fun configured(format: Format) {
        analysable = format.sampleMimeType == MimeTypes.AUDIO_RAW &&
            (format.pcmEncoding == C.ENCODING_PCM_16BIT || format.pcmEncoding == C.ENCODING_PCM_FLOAT)
        if (!analysable) return
        channels = format.channelCount.coerceAtLeast(1)
        encoding = format.pcmEncoding
        if (format.sampleRate != sampleRate && format.sampleRate > 0) {
            sampleRate = format.sampleRate
            analyzer = SpectralAnalyzer(sampleRate)
            sounds?.reset()
        }
    }

    /** A seek or a new stream: what was analysed will never play. */
    private fun flushed() {
        midRing.fill(0f); sideRing.fill(0f)
        sinceHop = 0
        lastPts = Long.MIN_VALUE
        clock = null
        sounds?.reset()
        synchronized(ring) { ring.fill(null) }
        loud.clear()
    }

    internal fun heard(posUs: Long) {
        clock = Clock(posUs, System.nanoTime(), playing, speed)
    }

    private fun measure(buffer: ByteBuffer, ptsUs: Long) {
        val b = buffer.duplicate().order(ByteOrder.nativeOrder())
        val float = encoding == C.ENCODING_PCM_FLOAT
        val frameBytes = channels * if (float) 4 else 2
        val start = b.position()
        loud.push(ptsUs, b.remaining() / frameBytes, sampleRate) { i ->
            val at = start + i * frameBytes
            if (float) b.getFloat(at) else b.getShort(at) / 32768f
        }
    }

    /**
     * How strongly the music reaching the speaker is playing, 0 to 1, or null when that is not
     * known (just after a seek, or audio the phone's own chip decodes). Asking is what keeps it
     * measured, and it never starts the analysis the lights need.
     */
    fun loudness(): Float? {
        loudWantedUntil = System.nanoTime() + WANT_NANOS
        return audibleNowUs()?.let(loud::at)
    }

    private fun read(buffer: ByteBuffer, ptsUs: Long) {
        val b = buffer.duplicate().order(ByteOrder.nativeOrder())
        val float = encoding == C.ENCODING_PCM_FLOAT
        val frameBytes = channels * if (float) 4 else 2
        var sample = 0L
        while (b.remaining() >= frameBytes) {
            var l = 0f
            var r = 0f
            var sum = 0f
            for (ch in 0 until channels) {
                val s = if (float) b.float else b.short / 32768f
                sum += s
                if (ch == 0) l = s else if (ch == 1) r = s
            }
            midRing[ringPos] = sum / channels
            // Side only means something for plain stereo; mono and surround count as all centre
            sideRing[ringPos] = if (channels == 2) (l - r) / 2 else 0f
            ringPos = (ringPos + 1) % midRing.size
            sample++
            if (++sinceHop >= analyzer.hop) {
                sinceHop = 0
                // Filed under the media time of the window's centre, where a hit inside it shows most
                val newestUs = ptsUs + sample * 1_000_000L / sampleRate
                analyse(newestUs - analyzer.size / 2 * 1_000_000L / sampleRate)
            }
        }
    }

    private fun analyse(atUs: Long) {
        val n = midRing.size
        for (i in 0 until n) {
            val j = (ringPos + i) % n
            midFrame[i] = midRing[j]
            sideFrame[i] = sideRing[j]
        }
        val f = analyzer.analyze(midFrame, if (channels == 2) sideFrame else null)
        bassAvg += 0.004f * (f.bass - bassAvg)
        midAvg += 0.004f * (f.mid - midAvg)
        trebleAvg += 0.004f * (f.treble - trebleAvg)
        // The visualizer's beat: bass well above its running average, decaying over ~150 ms
        beat = max(beat * 0.92f, ((f.bass / max(bassAvg, 1e-4f)) - 1.4f).coerceIn(0f, 1f))
        val levels = Levels(norm(f.bass, bassAvg), norm(f.mid, midAvg), norm(f.treble, trebleAvg), beat)
        val classes = sounds?.push(analyzer.features)
        synchronized(ring) {
            ring[head] = Entry(atUs, f, levels)
            head = (head + 1) % ring.size
            // The classifier answers for a hop a few back, once it has heard what follows it
            if (classes != null) {
                val back = ring[Math.floorMod(head - 1 - sounds!!.lookahead, ring.size)]
                if (back != null) back.frame = withClasses(back.frame, classes)
            }
        }
    }

    /** [f] with [SoundModel]'s probabilities. */
    fun withClasses(f: SpectralFrame, p: FloatArray) = f.copy(
        voice = p[SoundModel.VOICE], drum = p[SoundModel.DRUM], note = p[SoundModel.NOTE], sung = p[SoundModel.SUNG],
        kick = if (p.size > SoundModel.KICK) p[SoundModel.KICK] else -1f,
    )

    private fun norm(v: Float, avg: Float) = (v / max(avg * 2.2f, 1e-4f)).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    /**
     * The media time reaching the speaker now, in the sink's timebase; null before anything
     * played. Between the sink's reports (about every 10 ms while playing) it runs on at the
     * playback speed, at most [MAX_EXTRAPOLATE_US] past the last one.
     */
    fun audibleNowUs(): Long? {
        val c = clock ?: return null
        if (!c.playing) return c.posUs
        val elapsedUs = ((System.nanoTime() - c.atNanos) / 1000 * c.speed).toLong()
        return c.posUs + elapsedUs.coerceIn(0, MAX_EXTRAPOLATE_US)
    }

    /** The levels that are reaching the speaker now. */
    fun audible(): Levels {
        want()
        val target = audibleNowUs() ?: return Levels()
        synchronized(ring) {
            var best: Entry? = null
            for (e in ring) if (e != null && e.atUs <= target && (best == null || e.atUs > best.atUs)) best = e
            return best?.takeIf { target - it.atUs < 500_000 }?.levels ?: Levels()
        }
    }

    /**
     * Every slice that reached the speaker in (fromUs, toUs], folded into one frame: the strongest
     * flux and levels (a 33 ms light frame must not miss a hit that fell between two reads), the
     * average voice measure. Null when nothing was analysed in that window (paused, buffering).
     */
    fun audibleSince(fromUs: Long, toUs: Long): SpectralFrame? {
        want()
        val frames = ArrayList<SpectralFrame>(8)
        synchronized(ring) {
            for (e in ring) if (e != null && e.atUs > fromUs && e.atUs <= toUs) frames += e.frame
        }
        return fold(frames)
    }

    private const val MAX_EXTRAPOLATE_US = 120_000L
    private const val WANT_NANOS = 2_000_000_000L

    /** Folds several hops into one, as [audibleSince] describes. */
    fun fold(frames: List<SpectralFrame>): SpectralFrame? {
        if (frames.isEmpty()) return null
        return SpectralFrame(
            lowFlux = frames.maxOf { it.lowFlux },
            highFlux = frames.maxOf { it.highFlux },
            lowDb = frames.maxOf { it.lowDb },
            highDb = frames.maxOf { it.highDb },
            vocalDb = frames.sumOf { it.vocalDb.toDouble() }.toFloat() / frames.size,
            voiceFlux = frames.maxOf { it.voiceFlux },
            voiceDb = frames.maxOf { it.voiceDb },
            airFlux = frames.maxOf { it.airFlux },
            noteFlux = frames.maxOf { it.noteFlux },
            sideNoteFlux = frames.maxOf { it.sideNoteFlux },
            bassNoteFlux = frames.maxOf { it.bassNoteFlux },
            loudDb = frames.maxOf { it.loudDb },
            voice = frames.maxOf { it.voice },
            drum = frames.maxOf { it.drum },
            note = frames.maxOf { it.note },
            sung = frames.sumOf { it.sung.toDouble() }.toFloat() / frames.size,
            kick = frames.maxOf { it.kick },
            bass = frames.maxOf { it.bass },
            mid = frames.maxOf { it.mid },
            treble = frames.maxOf { it.treble },
        )
    }
}
