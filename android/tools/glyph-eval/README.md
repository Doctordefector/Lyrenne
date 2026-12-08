# Glyph evaluation and training on real songs

The Glyph strip has three lights: **words** (blinks on each sung word), **beat** (the pulse, drums
or not) and **notes** (instruments). Their sound classifier is trained here, and the whole light
pipeline is scored here against a ground truth made from the songs themselves. Nothing in this
folder is part of the app build; the app ships only `src/main/resources/glyph/sound-classes.bin`.

## Pipeline

1. `separate.py <song> android/build/glyph-eval <name>`: Ultimate Vocal Remover's MDX-Net Inst
   HQ 3 (its ONNX file) through onnxruntime. Writes `<name>.mix.wav` (what the lights hear) and
   `<name>.vocals.wav` (mix minus UVR's instrumental).
2. Optional: `lrc.py android/build/glyph-eval/<name>.lrc "<artist>" "<title>" <seconds>` fetches
   synced lyrics from LrcLib, for the lyrics-led runs and as Whisper's prompt.
3. `transcribe.py <name>.vocals.wav <name>.words.json [lang|-] [<name>.lrc]`: faster-whisper
   large-v3 word timings on the vocal stem. It drops what Whisper invents: repetition loops,
   words under 0.35 probability, words over a silent vocal stem, and with an LRC, words outside
   any lyric line. Pass the language for non-English songs.
4. `check_lyrics.py <dir>`: checks the transcript against the published lyrics (word match, and
   how far each LRC stamp sits from the first matched Whisper word).
5. `remix.py <dir> 4`: training mixes, one song's vocals over other songs' instruments, so the
   classifier learns what a voice, a drum and a note sound like rather than these arrangements.
6. `truth.py <dir>`: `<name>.truth.json` with word starts, vocal-stem onsets, the beat grid (Ellis
   dynamic programming on the onset strength, comb tempo picker), drum and note onsets
   (harmonic/percussive split of the instrumental stem), singing spans and the tempo.
7. `./gradlew :android:testDebugUnitTest --tests '*GlyphEval*' --rerun` runs every `*.mix.wav`
   through the real `SpectralAnalyzer`, classifier and `GlyphKeys`. It writes `<name>.feat.bin`
   (the per-hop features), `<name>.glyph.csv` and `<name>.glyph-lyrics.csv` (lights per frame).
   It uses `build/glyph-eval/model.bin` when present, else the shipped model. A `sweep.txt`
   ("tag voiceInLine voiceAlone sungAlone note" per line) adds one CSV per tuning.
8. `train.py <dir> --holdout a,b,c --out build/glyph-eval/model.bin` trains with those songs (and
   every remix using them) kept out and scores the classifier on them; without `--holdout` it
   trains on everything (`--out` the shipped resource). Env `CTX`, `HID`, `HID2`, `EPOCHS`.
9. `score.py <dir> [name ...]`: per song and light, how many flashes land on a real event of
   their kind, against flashes thrown at random at the same rate; the beat light's tempo against
   the song's.
10. `features.py <dir>`: which analyzer feature carries which kind of sound (for feature work).

Setup: a venv with `faster-whisper`, `onnxruntime`, `numpy`; ffmpeg on PATH; UVR's model at
`S:\Apps\Ultimate Vocal Remover\models\MDX_Net_Models\UVR-MDX-NET-Inst_HQ_3.onnx` (change `MODEL`
in separate.py elsewhere).

## Results, 2026-12-08 (11 songs: pop, rap, rock, R&B, French, Russian, a TV theme)

Checked against outside sources first: LrcLib's line stamps sit 0 to 90 ms (median) after the
vocal-stem onsets, and the truth tempo matched the published BPM (songbpm, Tunebat) or its half
on all 11 songs.

Held-out songs (joji, toctoc, dexter, neyo, receive; the classifier never saw them or any remix
with them), full pipeline, against random flashes at the same rate:

- Words: 31 to 59% of word-light flashes on a vocal onset (random 12 to 32%); 0 to 3% while
  nobody sings.
- Notes: 25 to 53% on an instrument note (random 6 to 22%).
- Beat: 30 to 73% on the beat grid (random 18 to 29%); on all 11 songs 26 to 79%. The tempo
  settles within 3% of the published one on 9 of 11; Joji's ballad settles at 4:3 of it and the
  Dexter theme at 3:2, both of which are musical readings of those songs.
