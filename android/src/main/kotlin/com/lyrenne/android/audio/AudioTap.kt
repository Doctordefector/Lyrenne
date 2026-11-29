package com.lyrenne.android.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/** Loudness of the music right now, each 0..1: bass, mids, treble, and a beat flash. */
data class Levels(val bass: Float = 0f, val mid: Float = 0f, val treble: Float = 0f, val beat: Float = 0f)

/**
 * Reads the decoded audio Lyrenne is about to play, so lights can move with it. A copy of our own
 * PCM through Media3's TeeAudioProcessor: no RECORD_AUDIO prompt (Android's Visualizer would need
 * one), full quality, and it only ever hears Lyrenne.
 *
 * Bands come from two one-pole filters rather than an FFT: three numbers are all a strip of LEDs
 * can show, and this costs a few multiplies per sample. The tee runs ahead of the speaker by the
 * output buffer, so readers ask for levels [LATENCY_MS] in the past.
 */
@OptIn(UnstableApi::class)
object AudioTap : TeeAudioProcessor.AudioBufferSink {
    const val LATENCY_MS = 140L

    private var sampleRate = 44100
    private var channels = 2
    private var encoding = C.ENCODING_PCM_16BIT
    private var low = 0f
    private var lowState = 0f
    private var highPrev = 0f
    private var highState = 0f
    private var lowCoef = coef(150f)
    private var highCoef = coef(4000f)

    // Slow-moving averages so quiet and loud masters both use the full range of the lights
    private var bassAvg = 0.05f
    private var midAvg = 0.05f
    private var trebleAvg = 0.02f
    private var beat = 0f

    private val ring = arrayOfNulls<Pair<Long, Levels>>(64)
    private var head = 0

    private fun coef(hz: Float) = 1f - exp(-2f * Math.PI.toFloat() * hz / sampleRate)

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        sampleRate = sampleRateHz
        channels = channelCount.coerceAtLeast(1)
        this.encoding = encoding
        lowCoef = coef(150f)
        highCoef = coef(4000f)
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        val b = buffer.duplicate().order(ByteOrder.nativeOrder())
        val frameBytes = channels * if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        if (frameBytes <= 0) return
        var sumLow = 0.0
        var sumMid = 0.0
        var sumHigh = 0.0
        var n = 0
        while (b.remaining() >= frameBytes) {
            var mono = 0f
            repeat(channels) {
                mono += if (encoding == C.ENCODING_PCM_FLOAT) b.float else b.short / 32768f
            }
            mono /= channels
            lowState += lowCoef * (mono - lowState)
            low = lowState
            highState += highCoef * (mono - highState)
            val high = mono - highState
            val mid = mono - low - high
            sumLow += (low * low).toDouble()
            sumMid += (mid * mid).toDouble()
            sumHigh += (high * high).toDouble()
            highPrev = high
            n++
        }
        if (n == 0) return
        val bass = sqrt(sumLow / n).toFloat()
        val mid = sqrt(sumMid / n).toFloat()
        val treble = sqrt(sumHigh / n).toFloat()
        bassAvg += 0.01f * (bass - bassAvg)
        midAvg += 0.01f * (mid - midAvg)
        trebleAvg += 0.01f * (treble - trebleAvg)
        // A beat is bass jumping well above its running average; it decays over ~150 ms
        beat = max(beat * 0.8f, ((bass / max(bassAvg, 1e-4f)) - 1.4f).coerceIn(0f, 1f))
        val levels = Levels(
            bass = norm(bass, bassAvg),
            mid = norm(mid, midAvg),
            treble = norm(treble, trebleAvg),
            beat = beat,
        )
        synchronized(ring) {
            ring[head] = System.nanoTime() / 1_000_000 to levels
            head = (head + 1) % ring.size
        }
    }

    private fun norm(v: Float, avg: Float) = (v / max(avg * 2.2f, 1e-4f)).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    /** The levels that are reaching the speaker now. */
    fun audible(): Levels {
        val target = System.nanoTime() / 1_000_000 - LATENCY_MS
        synchronized(ring) {
            var best: Pair<Long, Levels>? = null
            for (e in ring) {
                if (e != null && e.first <= target && (best == null || e.first > best.first)) best = e
            }
            return best?.takeIf { abs(target - it.first) < 500 }?.second ?: Levels()
        }
    }
}
