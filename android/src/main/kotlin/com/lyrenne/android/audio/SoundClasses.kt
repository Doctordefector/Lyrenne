package com.lyrenne.android.audio

import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.max

/**
 * What kind of sound starts at each moment of the music: a voice, a drum hit, an instrument note,
 * and whether someone is singing at all. Feeds the three Glyph lights (GlyphKeys).
 *
 * A small neural network (two hidden layers) over [SpectralAnalyzer.features], read for a few hops
 * before and after the one it judges (11.6 ms each). Lookahead costs nothing here: decoded audio
 * reaches AudioTap at least the AudioTrack buffer (250 ms and more) before it is heard.
 *
 * Trained offline by `android/tools/glyph-eval/train.py` on real songs, with the answers taken from
 * the songs themselves: Ultimate Vocal Remover splits each into vocals and instruments, the vocal
 * stem's onsets are the voice, the instruments' percussive and harmonic parts (median filtering)
 * the drums and the notes. Each song's vocals were also laid over other songs' instruments, so the
 * network learns what a voice is rather than how those songs were mixed. On songs it never saw, 87
 * to 96% of its drum flashes land on a real hit (random flashes: 38 to 49%), notes 25 to 48% (10 to
 * 16%), voice 33 to 54% (19 to 21%). Voices are the hard part, which is why synced lyrics lead
 * the vocal light whenever a song has them.
 */
class SoundModel private constructor(
    val features: Int,
    val context: IntArray,
    private val w1: FloatArray, private val b1: FloatArray,
    private val w2: FloatArray, private val b2: FloatArray,
    private val w3: FloatArray, private val b3: FloatArray,
    private val hidden1: Int, private val hidden2: Int, val classes: Int,
) {
    private val h1 = FloatArray(hidden1)
    private val h2 = FloatArray(hidden2)

    /** Probabilities 0..1 into [out] ([VOICE], [DRUM], [NOTE], [SUNG]); [input] is the stacked context. */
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
            out[c] = 1f / (1f + exp(-z))
        }
    }

    companion object {
        const val VOICE = 0
        const val DRUM = 1
        const val NOTE = 2
        const val SUNG = 3
        private const val RESOURCE = "/glyph/sound-classes.bin"

        /** The model shipped with the app; null if it is missing or was trained on other features. */
        val shipped: SoundModel? by lazy {
            runCatching { SoundModel::class.java.getResourceAsStream(RESOURCE)?.use { read(it) } }.getOrNull()
                ?.takeIf { it.features == SpectralAnalyzer.FEATURES }
        }

        fun read(stream: InputStream): SoundModel {
            val bytes = DataInputStream(stream).readBytes()
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(b.int == 2) { "unknown sound model version" }
            val features = b.int
            val ctx = b.int
            val hidden1 = b.int
            val hidden2 = b.int
            val classes = b.int
            val context = IntArray(ctx) { b.int }
            fun floats(n: Int) = FloatArray(n) { b.float }
            return SoundModel(
                features, context,
                floats(features * ctx * hidden1), floats(hidden1),
                floats(hidden1 * hidden2), floats(hidden2),
                floats(hidden2 * classes), floats(classes),
                hidden1, hidden2, classes,
            )
        }
    }
}

/**
 * [SoundModel] over a live stream of hops. [push] each hop's features in order; once the hops it
 * looks ahead to have arrived, it answers for the hop [lookahead] back. The start of a stream
 * repeats its first hop for the context before it, as training did.
 */
class SoundStream(private val model: SoundModel) {
    val lookahead = model.context.max()
    private val behind = -model.context.min()
    private val span = behind + lookahead + 1
    private val history = Array(span) { FloatArray(model.features) }
    private var count = 0L
    private val input = FloatArray(model.features * model.context.size)
    private val out = FloatArray(model.classes)

    fun reset() { count = 0 }

    /** Probabilities for the hop [lookahead] before this one, or null while it is not known yet. Reused array. */
    fun push(features: FloatArray): FloatArray? {
        features.copyInto(history[(count % span).toInt()])
        count++
        val target = count - 1 - lookahead
        if (target < 0) return null
        for ((c, offset) in model.context.withIndex()) {
            // Before the stream started: the first hop stands in, as edge padding did in training
            val hop = (target + offset).coerceAtLeast(0)
            history[(hop % span).toInt()].copyInto(input, c * model.features)
        }
        model.run(input, out)
        return out
    }
}
