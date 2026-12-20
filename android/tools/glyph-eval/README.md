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

## Version 3 model, 2026-12-20 (about 300 songs, Demucs stems, GRU)

The shipped model is now a small recurrent network (SoundModel version 3: relu input layer, one
32-unit GRU, sigmoid output; 11,399 weights, 45 KB, about 11 thousand multiply-adds per hop, a
seventh of the version 2 model). It outputs vocal, drums, notes, sung, then kick, hat, bass; the app
reads the first four and puts kick on the frame.

Pipeline (Python venv with torch+CUDA, demucs, soundfile; ffmpeg on PATH; keep caches off C:):

1. `stems.py <music dir> <data dir>`: Demucs htdemucs_ft on the GPU, four mono stem FLACs per song
   (about 12 s a song on an RTX 5070 Ti), `songs.json` maps names to sources.
2. `mixwav.py <dir>`: the mix back as WAV for truth and GlyphEval (temporary, delete after).
3. `truth4.py <dir>`: every label from its own stem, kept only when audible in the mix.
4. GlyphEval with `GLYPH_EVAL_DIR=<dir> GLYPH_EVAL_FEAT_ONLY=1 GLYPH_EVAL_SKIP_DONE=1
   GLYPH_EVAL_THREADS=12 GLYPH_EVAL_HEAP=6g` for the app's features.
5. `remix4.py <dir> 2 --exclude <holdout> --from I --limit 100`: stems of four different songs
   panned into one 60 s mix; then truth and features again; delete their WAVs and FLACs.
6. `gru_exp.py <dir> --holdout-file holdout.txt --out model.bin`: trains (seconds on the GPU),
   writes version 3, scores the held-out songs through the exported file with a numpy copy of the
   app's forward pass. `train4.py` trains the version 2 MLP the same way, for comparison.
7. GlyphEval on the held-out mixes with `model.bin` (and `sweep.txt`), then `sweepscore.py` (words
   and notes: precision, recall, F1, flashes while nobody sings) and `beatscore.py` (beat grid,
   tempo). `score.py` reports precision only, which a light that rarely fires wins.

Held-out results (30 songs neither model trained on, also kept out of every remix; labels from
the stems; through the real GlyphKeys):

| | old v2 (11 songs) | v3 GRU |
|---|---|---|
| words: flashes on a vocal onset | 42% | 59% |
| words: flashes while nobody sings | 35% | 9% |
| notes: notes that got a flash (flashes on a note) | 32% (70%) | 60% (78%) |
| beat: flashes on the beat grid | 39% | 47% |
| beat: tempo right, or half/double | 24/30 | 27/30 |

What did not help, so nobody re-tries it blind: ten times the songs over the version 2 MLP
(+1 point), a bigger MLP (96/48, +1), sharper inputs (40 mel bands mid and side, -2), lookahead
of 186 ms (+2). Vocal onset F1 sits near 0.54 whatever the model; two separators' labels agree at
about 0.85, so the limit is what a full mix reveals of soft syllables, not the labels. The GRU's
gain is "someone is singing" (88% of frames against 80%), which is what keeps the words light dark
in instrumentals.

Two things the GRU needed in GlyphKeys/BeatTracker: the tempo is now read from the accent's rise
(`Tuning.accentRise`, under `RISE_FLOOR` ignored), because a recurrent model holds a hit's
probability up for a few frames and those plateaus smeared the tempo by 4 to 7%; and the
tracker's silence guard (`SILENT_MEAN`) is lower to match those sparse impulses.

`SoundModel` keeps scratch arrays: one instance per thread (GlyphEval makes one per song).
