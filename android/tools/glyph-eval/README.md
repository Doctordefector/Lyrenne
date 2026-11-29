# Glyph evaluation on real songs

Scores the vocal Glyph zone against a ground truth made from the song itself:

1. `separate.py <song> android/build/glyph-eval <name>`: runs Ultimate Vocal Remover's
   MDX-Net Inst HQ 3 model (its ONNX file, from a local UVR install) with onnxruntime. Writes
   `<name>.mix.wav` (what the lights hear) and `<name>.vocals.wav` (mix minus UVR's instrumental).
2. `transcribe.py android/build/glyph-eval/<name>.vocals.wav android/build/glyph-eval/<name>.words.json [lang]`:
   faster-whisper word timestamps on the vocal stem. Pass the language for non-English songs; it
   guesses badly on sung Russian.
3. Optional: `lrc.py android/build/glyph-eval/<name>.lrc "<artist>" "<title>" <seconds>` fetches synced
   lyrics from LrcLib, so the run also scores the lyrics-led mode.
4. `./gradlew :android:testDebugUnitTest --tests '*GlyphEval*' --rerun` runs every `*.mix.wav`
   through the real analyzer and `GlyphKeys` and writes `<name>.glyph.csv` (and
   `<name>.glyph-lyrics.csv`). A `sweep.txt` there ("tag strictK strictMin strictRatio lineK
   lineMin lineRatio" per line) adds one CSV per tuning.
5. `score.py android/build/glyph-eval` prints, per song: how much of the singing and of the silence
   the vocal zone lit, how many Whisper words and vocal-stem onsets got a flash, and how many
   flashes landed on a real onset (the "in sync" number).

Setup: a venv with `faster-whisper` (CPU works; the GPU needs cuBLAS/cuDNN DLLs), ffmpeg on PATH,
UVR's model at `S:\Apps\Ultimate Vocal Remover\models\MDX_Net_Models\UVR-MDX-NET-Inst_HQ_3.onnx`
(change `MODEL` in separate.py elsewhere). Nothing here is part of the app build.

Results on 2026-11-29 (four songs, the shipped tuning): clean mixes put 88 to 96% of vocal flashes
on a real vocal onset; a dense pop mix flashes rarely (0.07 a second, 57% on onsets); a song over
an accordion stays the weak case (36%), since the accordion fills the same centred harmonics a
voice does. Word-timed lyrics (BetterLyrics) are what make those songs right.
