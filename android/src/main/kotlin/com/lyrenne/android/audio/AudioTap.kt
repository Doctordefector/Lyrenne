package com.lyrenne.android.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max

/** Loudness of the music right now, each 0..1: bass, mids, treble, and a beat flash. */
data class Levels(val bass: Float = 0f, val mid: Float = 0f, val treble: Float = 0f, val beat: Float = 0f)

/**
 * Reads the decoded audio Lyrenne is about to play, so lights can move with it. A copy of our own
 * PCM through Media3's TeeAudioProcessor: no RECORD_AUDIO prompt (Android's Visualizer would need
 * one), full quality, and it only ever hears Lyrenne.
 *
 * Every 512 samples the last 2048 go through [SpectralAnalyzer], which gives onsets (spectral flux)
 * for the Glyph beat zones, a centre-panned voice-band measure for the vocal zone, and band levels
 * for the visualizer. The tee runs ahead of the speaker by the output buffer, so readers ask for
 * what was analysed [LATENCY_MS] ago.
 */
@OptIn(UnstableApi::class)
object AudioTap : TeeAudioProcessor.AudioBufferSink {
    const val LATENCY_MS = 140L

    private var channels = 2
    private var encoding = C.ENCODING_PCM_16BIT
    private var sampleRate = 44100
    private var analyzer = SpectralAnalyzer(sampleRate)
    private val midRing = FloatArray(analyzer.size)
    private val sideRing = FloatArray(analyzer.size)
    private val midFrame = FloatArray(analyzer.size)
    private val sideFrame = FloatArray(analyzer.size)
    private var ringPos = 0
    private var sinceHop = 0

    // Slow-moving averages so quiet and loud masters both use the full range of the visualizer
    private var bassAvg = 0.05f
    private var midAvg = 0.05f
    private var trebleAvg = 0.02f
    private var beat = 0f

    private class Entry(val atMs: Long, val frame: SpectralFrame, val levels: Levels)
    private val ring = arrayOfNulls<Entry>(512)   // about 6 s of hops
    private var head = 0

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        channels = channelCount.coerceAtLeast(1)
        this.encoding = encoding
        if (sampleRateHz != sampleRate) {
            sampleRate = sampleRateHz
            analyzer = SpectralAnalyzer(sampleRate)
        }
        midRing.fill(0f); sideRing.fill(0f)
        sinceHop = 0
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        val b = buffer.duplicate().order(ByteOrder.nativeOrder())
        val float = encoding == C.ENCODING_PCM_FLOAT
        val frameBytes = channels * if (float) 4 else 2
        if (frameBytes <= 0) return
        val arrived = System.nanoTime() / 1_000_000
        var hops = 0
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
            if (++sinceHop >= SpectralAnalyzer.HOP) {
                sinceHop = 0
                // A buffer holds several hops of audio that will play one after another, so each
                // gets its own time rather than all sharing the moment the buffer arrived
                analyse(arrived + hops * SpectralAnalyzer.HOP * 1000L / sampleRate)
                hops++
            }
        }
    }

    private fun analyse(atMs: Long) {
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
        synchronized(ring) {
            ring[head] = Entry(atMs, f, levels)
            head = (head + 1) % ring.size
        }
    }

    private fun norm(v: Float, avg: Float) = (v / max(avg * 2.2f, 1e-4f)).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    private fun nowMs() = System.nanoTime() / 1_000_000

    /** The levels that are reaching the speaker now. */
    fun audible(): Levels {
        val target = nowMs() - LATENCY_MS
        synchronized(ring) {
            var best: Entry? = null
            for (e in ring) {
                if (e != null && e.atMs <= target && (best == null || e.atMs > best.atMs)) best = e
            }
            return best?.takeIf { abs(target - it.atMs) < 500 }?.levels ?: Levels()
        }
    }

    /** The audible clock that [audibleSince] reads up to. */
    fun audibleNowMs(): Long = nowMs() - LATENCY_MS

    /**
     * Every hop that reached the speaker in (fromMs, toMs], folded into one frame: the strongest
     * flux and levels (a 33 ms light frame must not miss a hit that fell between two reads), the
     * average voice measure. Null when nothing was analysed in that window (paused, buffering).
     */
    fun audibleSince(fromMs: Long, toMs: Long): SpectralFrame? {
        val frames = ArrayList<SpectralFrame>(8)
        synchronized(ring) {
            for (e in ring) if (e != null && e.atMs > fromMs && e.atMs <= toMs) frames += e.frame
        }
        return fold(frames)
    }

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
            loudDb = frames.maxOf { it.loudDb },
            bass = frames.maxOf { it.bass },
            mid = frames.maxOf { it.mid },
            treble = frames.maxOf { it.treble },
        )
    }
}
