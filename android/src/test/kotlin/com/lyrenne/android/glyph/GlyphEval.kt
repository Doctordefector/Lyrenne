package com.lyrenne.android.glyph

import com.lyrenne.android.audio.AudioTap
import com.lyrenne.android.audio.SpectralAnalyzer
import com.lyrenne.android.audio.SpectralFrame
import com.lyrenne.desktop.lyrics.LyricLine
import com.lyrenne.desktop.lyrics.LyricsParser
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Real songs through the real analyzer and GlyphKeys, for checking the lights against a ground
 * truth made elsewhere (UVR vocal stems, Whisper word timestamps; see android/tools/glyph-eval). Opt-in: does nothing unless
 * `android/build/glyph-eval/` holds `*.mix.wav` files (44.1 kHz stereo 16-bit). For each it writes
 * `<name>.glyph.csv` (audio only) and, when `<name>.lrc` sits beside it, `<name>.glyph-lyrics.csv`
 * (with the synced lyrics): one row per light frame with what each zone showed.
 */
class GlyphEval {
    @Test
    fun evaluateSongs() {
        val dir = File("build/glyph-eval")
        val songs = dir.listFiles { f -> f.name.endsWith(".mix.wav") }.orEmpty()
        for (song in songs) {
            val (left, right) = readWav(song)
            val analyzer = SpectralAnalyzer(44100)
            val n = analyzer.size
            val frames = ArrayList<SpectralFrame>()
            var end = n
            val mid = FloatArray(n)
            val side = FloatArray(n)
            while (end <= left.size) {
                for (i in 0 until n) {
                    mid[i] = (left[end - n + i] + right[end - n + i]) / 2
                    side[i] = (left[end - n + i] - right[end - n + i]) / 2
                }
                frames += analyzer.analyze(mid, side)
                end += SpectralAnalyzer.HOP
            }
            val name = song.name.removeSuffix(".mix.wav")
            val lrc = File(dir, "$name.lrc").takeIf { it.exists() }?.let { LyricsParser.parse(it.readText()).orEmpty() }
            // sweep.txt: "tag strictK strictMin strictRatio lineK lineMin lineRatio" per line, to compare tunings
            val sweep = File(dir, "sweep.txt").takeIf { it.exists() }?.readLines().orEmpty().filter { it.isNotBlank() }.map { l ->
                val p = l.trim().split(' ').filter { it.isNotEmpty() }
                p[0] to VoiceTuning(p[1].toFloat(), p[2].toFloat(), p[3].toFloat(), p[4].toFloat(), p[5].toFloat(), p[6].toFloat())
            }
            for ((tag, tuning) in listOf("" to VoiceTuning()) + sweep.map { ("@" + it.first) to it.second }) {
                File(dir, "$name.glyph$tag.csv").writeText(lights(frames, n, null, tuning))
                if (lrc != null) File(dir, "$name.glyph-lyrics$tag.csv").writeText(lights(frames, n, lrc, tuning))
            }
            println("GlyphEval ${song.name}: ${frames.size / 3} frames")
        }
    }

    private fun lights(frames: List<SpectralFrame>, n: Int, lyrics: List<LyricLine>?, tuning: VoiceTuning): String {
        val keys = GlyphKeys(36, tuning)
        val hopMs = SpectralAnalyzer.HOP * 1000.0 / 44100
        val out = StringBuilder("t_ms,kick,hit,voice,voiceFlux,vocalDb,voiceDb,loudDb\n")
        var previous = 0L
        frames.chunked(3).forEachIndexed { i, chunk ->
            // The frame ends where the newest hop's window ends: report the window's centre
            val tMs = ((i * 3 + 2) * hopMs + n / 2 * 1000.0 / 44100).toLong()
            val f = AudioTap.fold(chunk)!!
            val hint = lyrics?.let { LyricCues.hint(it, tMs, previous) } ?: LyricHint.Unknown
            previous = tMs
            val z = keys.step(f, (i * 3 * hopMs).toLong(), hint)
            fun lit(r: IntRange) = r.maxOf { z[it] } / 4095f
            out.append("$tMs,${lit(keys.keys.kick)},${lit(keys.keys.hit)},${lit(keys.keys.voice)},")
                .append("${f.voiceFlux},${f.vocalDb},${f.voiceDb},${f.loudDb}\n")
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
