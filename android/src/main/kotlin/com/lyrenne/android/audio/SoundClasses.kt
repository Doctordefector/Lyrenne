package com.lyrenne.android.audio

import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.tanh

/**
 * What kind of sound starts at each moment of the music: a voice, a drum hit, an instrument note,
 * and whether someone is singing at all; newer models also say kick, hat (cymbal and snare crack)
 * and bass note, after those four. Feeds the three Glyph lights (GlyphKeys).
 *
 * A small neural network over [SpectralAnalyzer.features], one hop (11.6 ms) at a time, that
 * answers for the hop a few hops back. Lookahead costs nothing here: decoded audio reaches
 * AudioTap at least the AudioTrack buffer (250 ms and more) before it is heard. Two kinds, by the
 * file's version:
 *
 * - **2, [Mlp]**: two hidden layers over a fixed window of hops around the judged one.
 * - **3, [Gru]**: an input layer, then a recurrent layer (GRU) that carries what it heard over the
 *   last seconds, so it knows a song is in a sung passage rather than judging every hop alone.
 *   About 11 thousand weights, a seventh of the version 2 model, and better at "someone is
 *   singing" (right 88% of the time on songs it never saw, against 80%).
 *
 * Trained offline in `android/tools/glyph-eval` (train4.py, gru_exp.py) on about 300 real songs,
 * with the answers taken from the songs themselves: Demucs splits each into vocals, drums, bass
 * and the rest, and each stem's onsets are that kind of sound. Stems of different songs are also
 * remixed together, so the network learns what a voice is rather than how those songs were mixed.
 * Voices are the hard part, which is why synced lyrics lead the vocal light whenever a song has them.
 */
sealed class SoundModel(val features: Int, val classes: Int) {
    /** How many hops after the judged one the model must have heard. */
    abstract val lookahead: Int

    /** Version 2: two hidden layers over the hops at [context] around the judged one. */
    class Mlp internal constructor(
        features: Int,
        val context: IntArray,
        private val w1: FloatArray, private val b1: FloatArray,
        private val w2: FloatArray, private val b2: FloatArray,
        private val w3: FloatArray, private val b3: FloatArray,
        private val hidden1: Int, private val hidden2: Int, classes: Int,
    ) : SoundModel(features, classes) {
        override val lookahead = context.max()
        private val h1 = FloatArray(hidden1)
        private val h2 = FloatArray(hidden2)

        /** Probabilities 0..1 into [out]; [input] is the stacked context. Not thread safe (scratch arrays). */
        fun run(input: FloatArray, out: FloatArray) {
            b1.copyInto(h1)
            var row = 0
            for (i in input.indices) {
                val x = input[i]
                if (x != 0f) for (j in 0 until hidden1) h1[j] += x * w1[row + j]
                row += hidden1
            }
            for (j in 0 until hidden1) h1[j] = max(0f, h1[j])
            b2.copyInto(h2)
            for (i in 0 until hidden1) {
                val x = h1[i]
                if (x != 0f) for (j in 0 until hidden2) h2[j] += x * w2[i * hidden2 + j]
            }
            for (j in 0 until hidden2) h2[j] = max(0f, h2[j])
            for (c in 0 until classes) {
                var z = b3[c]
                for (i in 0 until hidden2) z += h2[i] * w3[i * classes + c]
                out[c] = sigmoid(z)
            }
        }
    }

    /**
     * Version 3: relu input layer, one GRU layer (PyTorch's gates, order r, z, n), sigmoid output.
     * Each step's answer is for the hop [lookahead] before the one just pushed. The state lives in
     * [SoundStream], so one model can serve several streams.
     */
    class Gru internal constructor(
        features: Int, classes: Int,
        override val lookahead: Int,
        val units: Int,
        private val wIn: FloatArray, private val bIn: FloatArray,
        private val wIh: FloatArray, private val bIh: FloatArray,
        private val wHh: FloatArray, private val bHh: FloatArray,
        private val wOut: FloatArray, private val bOut: FloatArray,
    ) : SoundModel(features, classes) {
        /** Scratch space for one stream's [step]s. */
        class Scratch(units: Int) {
            internal val a = FloatArray(units)
            internal val gi = FloatArray(3 * units)
            internal val gh = FloatArray(3 * units)
        }

        /** One hop: updates [state] in place and writes the probabilities into [out]. */
        fun step(x: FloatArray, state: FloatArray, s: Scratch, out: FloatArray) {
            val h = units
            val a = s.a
            bIn.copyInto(a)
            var row = 0
            for (i in 0 until features) {
                val v = x[i]
                if (v != 0f) for (j in 0 until h) a[j] += v * wIn[row + j]
                row += h
            }
            for (j in 0 until h) a[j] = max(0f, a[j])
            matVec(a, wIh, bIh, s.gi, 3 * h)
            matVec(state, wHh, bHh, s.gh, 3 * h)
            for (j in 0 until h) {
                val r = sigmoid(s.gi[j] + s.gh[j])
                val z = sigmoid(s.gi[h + j] + s.gh[h + j])
                val n = tanh(s.gi[2 * h + j] + r * s.gh[2 * h + j])
                s.a[j] = (1 - z) * n + z * state[j]  // a is free again: hold the new state
            }
            s.a.copyInto(state)
            for (c in 0 until classes) {
                var z = bOut[c]
                for (i in 0 until h) z += state[i] * wOut[i * classes + c]
                out[c] = sigmoid(z)
            }
        }

        /** [out] = [v] (length rows) x [w] (rows x cols, row-major) + [b]. */
        private fun matVec(v: FloatArray, w: FloatArray, b: FloatArray, out: FloatArray, cols: Int) {
            b.copyInto(out)
            for (i in v.indices) {
                val x = v[i]
                if (x != 0f) {
                    val row = i * cols
                    for (j in 0 until cols) out[j] += x * w[row + j]
                }
            }
        }
    }

    companion object {
        const val VOICE = 0
        const val DRUM = 1
        const val NOTE = 2
        const val SUNG = 3
        /** Only in models with more than four classes. */
        const val KICK = 4
        const val HAT = 5
        const val BASS = 6
        private const val RESOURCE = "/glyph/sound-classes.bin"

        /** The model shipped with the app; null if it is missing or was trained on other features. */
        val shipped: SoundModel? by lazy {
            runCatching { SoundModel::class.java.getResourceAsStream(RESOURCE)?.use { read(it) } }.getOrNull()
                ?.takeIf { it.features == SpectralAnalyzer.FEATURES }
        }

        fun read(stream: InputStream): SoundModel {
            val bytes = DataInputStream(stream).readBytes()
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            fun floats(n: Int) = FloatArray(n) { b.float }
            return when (val version = b.int) {
                2 -> {
                    val features = b.int
                    val ctx = b.int
                    val hidden1 = b.int
                    val hidden2 = b.int
                    val classes = b.int
                    val context = IntArray(ctx) { b.int }
                    Mlp(
                        features, context,
                        floats(features * ctx * hidden1), floats(hidden1),
                        floats(hidden1 * hidden2), floats(hidden2),
                        floats(hidden2 * classes), floats(classes),
                        hidden1, hidden2, classes,
                    )
                }
                3 -> {
                    val features = b.int
                    val look = b.int
                    val inUnits = b.int
                    val units = b.int
                    val classes = b.int
                    require(inUnits == units) { "sound model: input layer and GRU must be the same size" }
                    Gru(
                        features, classes, look, units,
                        floats(features * units), floats(units),
                        floats(units * 3 * units), floats(3 * units),
                        floats(units * 3 * units), floats(3 * units),
                        floats(units * classes), floats(classes),
                    )
                }
                else -> error("unknown sound model version $version")
            }.also { require(!b.hasRemaining()) { "sound model: ${b.remaining()} bytes left over" } }
        }

        internal fun sigmoid(z: Float) = 1f / (1f + exp(-z))
    }
}

/**
 * [SoundModel] over a live stream of hops. [push] each hop's features in order; once the hops it
 * looks ahead to have arrived, it answers for the hop [lookahead] back. For a version 2 model the
 * start of a stream repeats its first hop for the context before it, as training did; a version 3
 * model starts from silence (zero state), as each training window did.
 */
class SoundStream(private val model: SoundModel) {
    val lookahead = model.lookahead
    private var count = 0L
    private val out = FloatArray(model.classes)

    // Version 2: the last hops, for the stacked context
    private val mlp = model as? SoundModel.Mlp
    private val behind = mlp?.let { -it.context.min() } ?: 0
    private val span = behind + lookahead + 1
    private val history = if (mlp != null) Array(span) { FloatArray(model.features) } else emptyArray()
    private val input = FloatArray(if (mlp != null) model.features * mlp.context.size else 0)

    // Version 3: the recurrent state
    private val gru = model as? SoundModel.Gru
    private val state = FloatArray(gru?.units ?: 0)
    private val scratch = gru?.let { SoundModel.Gru.Scratch(it.units) }

    fun reset() {
        count = 0
        state.fill(0f)
    }

    /** Probabilities for the hop [lookahead] before this one, or null while it is not known yet. Reused array. */
    fun push(features: FloatArray): FloatArray? {
        if (gru != null) {
            gru.step(features, state, scratch!!, out)
            count++
            return if (count - 1 - lookahead < 0) null else out
        }
        val m = mlp!!
        features.copyInto(history[(count % span).toInt()])
        count++
        val target = count - 1 - lookahead
        if (target < 0) return null
        for ((c, offset) in m.context.withIndex()) {
            // Before the stream started: the first hop stands in, as edge padding did in training
            val hop = (target + offset).coerceAtLeast(0)
            history[(hop % span).toInt()].copyInto(input, c * model.features)
        }
        m.run(input, out)
        return out
    }
}
