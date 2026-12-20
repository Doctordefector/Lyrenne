package com.lyrenne.android.glyph

import com.lyrenne.android.audio.AudioTap
import com.lyrenne.android.audio.SoundModel
import com.lyrenne.android.audio.SoundStream
import com.lyrenne.android.audio.SpectralAnalyzer
import com.lyrenne.android.audio.SpectralFrame
import com.lyrenne.desktop.lyrics.LyricLine
import com.lyrenne.desktop.lyrics.LyricsParser
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Real songs through the real analyzer, sound classifier and GlyphKeys, for scoring the lights
 * against a ground truth made from the songs themselves (stems, Whisper, a beat tracker checked
 * against published tempos; see android/tools/glyph-eval). Opt-in: does nothing unless
 * `android/build/glyph-eval/` holds `*.mix.wav` files (44.1 kHz stereo 16-bit). For each it writes:
 *
 * - `<name>.feat.bin`: the classifier's input per hop, for training it (train.py);
 * - `<name>.glyph.csv` (audio only) and, when `<name>.lrc` sits beside it, `<name>.glyph-lyrics.csv`
 *   (with the synced lyrics): one row per light frame, what each light showed and what the
 *   classifier said. Skipped for remixes ("a+b"), which only exist for training.
 *
 * The classifier is `build/glyph-eval/model.bin` when present (a model being tried), else the one
 * the app ships. `sweep.txt` ("tag voiceInLine voiceAlone sungAlone note [level]" per line; "level" feeds the tempo the accent level, not its rise) adds a CSV per
 * tuning of [GlyphKeys.Tuning].
 *
 * Env `GLYPH_EVAL_DIR` points it at another folder (the big stem dataset lives outside the
 * build tree), `GLYPH_EVAL_FEAT_ONLY=1` writes only the features, `GLYPH_EVAL_SKIP_DONE=1` skips
 * songs whose `.feat.bin` exists. `GLYPH_EVAL_THREADS` songs run at once (default 1; each holds the
 * whole song, ~150 MB, so give the test JVM `GLYPH_EVAL_HEAP`, e.g. 4g for 12 threads).
 */
class GlyphEval {
    @Test
    fun evaluateSongs() {
        val dir = File(System.getenv("GLYPH_EVAL_DIR") ?: "build/glyph-eval")
        val featOnly = System.getenv("GLYPH_EVAL_FEAT_ONLY") == "1"
        val skipDone = System.getenv("GLYPH_EVAL_SKIP_DONE") == "1"
        val songs = dir.listFiles { f -> f.name.endsWith(".mix.wav") }.orEmpty().sortedBy { it.name }
            .filter { !skipDone || !File(dir, it.name.removeSuffix(".mix.wav") + ".feat.bin").exists() }
        if (songs.isEmpty()) return
        // SoundModel reuses scratch arrays, so every song (thread) gets its own copy
        val modelBytes = File(dir, "model.bin").takeIf { it.exists() }?.readBytes()
            ?: SoundModel::class.java.getResourceAsStream("/glyph/sound-classes.bin")?.use { it.readBytes() }
        fun newModel() = modelBytes?.let { b -> runCatching { SoundModel.read(b.inputStream()) }.getOrNull() }
            ?.takeIf { it.features == SpectralAnalyzer.FEATURES }
        val model = newModel()
        val sweep = File(dir, "sweep.txt").takeIf { it.exists() }?.readLines().orEmpty().filter { it.isNotBlank() }.map { l ->
            val p = l.trim().split(' ').filter { it.isNotEmpty() }
            "@" + p[0] to GlyphKeys.Tuning(p[1].toFloat(), p[2].toFloat(), p[3].toFloat(), p[4].toFloat(), p.getOrNull(5) != "level")
        }
        val done = java.util.concurrent.atomic.AtomicInteger()
        val threads = System.getenv("GLYPH_EVAL_THREADS")?.toIntOrNull() ?: 1
        val pool = java.util.concurrent.ForkJoinPool(threads)
        try { pool.submit { songs.parallelStream().forEach { song ->
            val name = song.name.removeSuffix(".mix.wav")
            val (left, right) = readWav(song)
            val analyzer = SpectralAnalyzer(44100)
            val n = analyzer.size
            val stream = newModel()?.let { SoundStream(it) }
            val frames = ArrayList<SpectralFrame>()
            val feat = ByteArrayOutputStream()
            val featBuf = ByteBuffer.allocate(SpectralAnalyzer.FEATURES * 4).order(ByteOrder.LITTLE_ENDIAN)
            val mid = FloatArray(n)
            val side = FloatArray(n)
            var end = n
            while (end <= left.size) {
                for (i in 0 until n) {
                    mid[i] = (left[end - n + i] + right[end - n + i]) / 2
                    side[i] = (left[end - n + i] - right[end - n + i]) / 2
                }
                frames += analyzer.analyze(mid, side)
                featBuf.clear(); analyzer.features.forEach { featBuf.putFloat(it) }; feat.write(featBuf.array())
                // As AudioTap does: the classifier answers for the hop it has heard past
                stream?.push(analyzer.features)?.let { p ->
                    val i = frames.size - 1 - stream.lookahead
                    frames[i] = AudioTap.withClasses(frames[i], p)
                }
                end += analyzer.hop
            }
            // Per hop, little-endian float32, FEATURES each; hop i is centred at (i * HOP + n / 2) samples
            File(dir, "$name.feat.bin.tmp").also { it.writeBytes(feat.toByteArray()) }.renameTo(File(dir, "$name.feat.bin"))
            if (name.contains("+") || model == null || featOnly) {
                println("GlyphEval features ${done.incrementAndGet()}/${songs.size} $name")
                return@forEach
            }
            val lrc = File(dir, "$name.lrc").takeIf { it.exists() }?.let { LyricsParser.parse(it.readText()).orEmpty() }
            for ((tag, tuning) in listOf("" to GlyphKeys.Tuning()) + sweep) {
                File(dir, "$name.glyph$tag.csv").writeText(lights(frames, n, null, tuning))
                if (lrc != null) File(dir, "$name.glyph-lyrics$tag.csv").writeText(lights(frames, n, lrc, tuning))
            }
            println("GlyphEval $name: ${frames.size / 3} frames")
        } }.get() } finally { pool.shutdown() }
    }

    private fun lights(frames: List<SpectralFrame>, n: Int, lyrics: List<LyricLine>?, tuning: GlyphKeys.Tuning): String {
        val keys = GlyphKeys(36, tuning)
        val hopMs = SpectralAnalyzer.HOP * 1000.0 / 44100
        val out = StringBuilder("t_ms,beat,words,notes,voice,drum,note,sung,bpm,kick\n")
        var previous = 0L
        frames.chunked(3).forEachIndexed { i, chunk ->
            // A light frame is "now": the centre of its newest hop's window reaching the speaker
            val tMs = ((i * 3 + chunk.size - 1) * hopMs + n / 2 * 1000.0 / 44100).toLong()
            val f = AudioTap.fold(chunk)!!
            val hint = lyrics?.let { LyricCues.hint(it, tMs, previous) } ?: LyricHint.Unknown
            previous = tMs
            val z = keys.step(f, tMs, hint)
            fun lit(r: IntRange) = r.maxOf { z[it] } / 4095f
            out.append("$tMs,${lit(keys.keys.beat)},${lit(keys.keys.words)},${lit(keys.keys.notes)},")
                .append("${f.voice},${f.drum},${f.note},${f.sung},${keys.bpm.toInt()},${f.kick}\n")
        }
        return out.toString()
    }

    private fun readWav(f: File): Pair<FloatArray, FloatArray> {
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        b.position(12)
        while (b.remaining() >= 8) {
            val id = ByteArray(4).also { b.get(it) }.toString(Charsets.US_ASCII)
            val size = b.int
            if (id != "data") { b.position(b.position() + size); continue }
            val count = size / 4
            val l = FloatArray(count)
            val r = FloatArray(count)
            for (i in 0 until count) { l[i] = b.short / 32768f; r[i] = b.short / 32768f }
            return l to r
        }
        error("no data chunk in ${f.name}")
    }
}
