"""Training mixes for the sound classifier: one song's vocal stem over another song's instruments.

usage: remix.py <dir> <per-song> [seed]
For each song with real singing, its vocals go over <per-song> other songs' instrumentals (mix
minus vocals), 90 s from the middle of each, at a random vocal level (-5 to +3 dB). Writes
"<voice>+<band>.mix.wav" and ".vocals.wav", so truth.py and GlyphEval treat them like songs.
Pairing voices with bands they were never mixed with is what stops the classifier learning
these songs' arrangements instead of what a voice, a drum and an instrument sound like.
"""
import os, random, sys, wave
import numpy as np

SR, SECONDS = 44100, 90


def read(path):
    with wave.open(path) as w:
        return np.frombuffer(w.readframes(w.getnframes()), dtype="<i2").reshape(-1, 2).astype(np.float32) / 32768


def write(path, x):
    with wave.open(path, "wb") as w:
        w.setnchannels(2); w.setsampwidth(2); w.setframerate(SR)
        w.writeframes((np.clip(x, -1, 1) * 32767).astype("<i2").tobytes())


def middle(x):
    n = SECONDS * SR
    a = max(0, (len(x) - n) // 2)
    return x[a:a + n]


d, per = sys.argv[1], int(sys.argv[2])
rnd = random.Random(int(sys.argv[3]) if len(sys.argv) > 3 else 7)
songs = sorted(f[:-len(".vocals.wav")] for f in os.listdir(d) if f.endswith(".vocals.wav") and "+" not in f)
for voice in songs:
    v = read(os.path.join(d, voice + ".vocals.wav"))
    # Only songs where someone really sings lend a voice
    if np.mean(v ** 2) < 1e-4:
        continue
    for band in rnd.sample([s for s in songs if s != voice], per):
        m = read(os.path.join(d, band + ".mix.wav"))
        inst = middle(m - read(os.path.join(d, band + ".vocals.wav")))
        voc = middle(v)[:len(inst)] * 10 ** (rnd.uniform(-5, 3) / 20)
        inst = inst[:len(voc)]
        name = f"{voice}+{band}"
        write(os.path.join(d, name + ".mix.wav"), inst + voc)
        write(os.path.join(d, name + ".vocals.wav"), voc)
        print(name, f"vocal rms {10 * np.log10(np.mean(voc ** 2) + 1e-12):.0f} dB")
