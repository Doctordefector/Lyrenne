"""Scores the vocal Glyph zone against UVR vocal stems and Whisper word timestamps.

usage: score.py <dir> [name ...]
For each name needs <name>.vocals.wav, <name>.words.json and <name>.glyph.csv in <dir>.

- Singing: UVR vocal stem RMS within 30 dB of its loudest 5% (and above -50 dBFS), per light frame.
- Words: Whisper word starts on the vocal stem (low-confidence words kept: singing is hard for it).
- A flash: the vocal zone going from dark to lit.
Reports how much of the singing is lit, how much of the silence is lit (should be near zero),
how many words get a flash near their start, and how many flashes land on singing.
"""
import csv, json, os, sys, wave
import numpy as np


def stem_activity(path, times_ms):
    with wave.open(path) as w:
        x = np.frombuffer(w.readframes(w.getnframes()), dtype="<i2").reshape(-1, 2).astype(np.float32) / 32768
    mono = x.mean(axis=1)
    out = []
    for t in times_ms:
        c = int(t * 44.1)
        seg = mono[max(0, c - 768):c + 768]
        out.append(10 * np.log10(np.mean(seg ** 2) + 1e-12) if len(seg) else -120.0)
    db = np.array(out)
    ref = np.percentile(db, 95)
    return (db > ref - 30) & (db > -50), db


def score(d, name, suffix=".glyph.csv"):
    rows = list(csv.DictReader(open(os.path.join(d, name + suffix))))
    t = np.array([float(r["t_ms"]) for r in rows])
    voice = np.array([float(r["voice"]) for r in rows]) > 0
    kick = np.array([float(r["kick"]) for r in rows]) > 0
    hit = np.array([float(r["hit"]) for r in rows]) > 0
    singing, sdb = stem_activity(os.path.join(d, name + ".vocals.wav"), t)
    # Vocal onsets straight from the stem: a rise of 6 dB or more over ~70 ms into singing
    rise = np.zeros_like(sdb)
    rise[2:] = sdb[2:] - np.minimum(sdb[1:-1], sdb[:-2])
    cand = np.where((rise >= 6) & singing)[0]
    stem_onsets = []
    for i in cand:
        if not stem_onsets or t[i] - stem_onsets[-1] > 120:
            stem_onsets.append(t[i])
    stem_onsets = np.array(stem_onsets)
    words = json.load(open(os.path.join(d, name + ".words.json"), encoding="utf-8"))["words"]
    starts = np.array([w["start"] * 1000 for w in words])

    flashes = t[1:][voice[1:] & ~voice[:-1]]
    word_hit = [np.any((flashes >= s - 150) & (flashes <= s + 250)) for s in starts]
    onset_hit = [np.any((flashes >= o - 100) & (flashes <= o + 150)) for o in stem_onsets]
    flash_sync = [np.any((stem_onsets >= f - 150) & (stem_onsets <= f + 100)) for f in flashes] if len(stem_onsets) else []
    # A flash counts as on singing when singing is going on within 150 ms of it
    def near_singing(ft):
        m = (t >= ft - 150) & (t <= ft + 150)
        return singing[m].any()
    on_singing = [near_singing(f) for f in flashes]
    dur = (t[-1] - t[0]) / 1000
    beat_flashes = int(np.sum(kick[1:] & ~kick[:-1]) + np.sum(hit[1:] & ~hit[:-1]))
    return {
        "song": name + suffix.replace(".glyph", "").replace(".csv", ""),
        "singing %": round(100 * singing.mean()),
        "lit while singing %": round(100 * voice[singing].mean()) if singing.any() else 0,
        "lit while silent %": round(100 * voice[~singing].mean()) if (~singing).any() else 0,
        "words": len(starts),
        "words flashed %": round(100 * np.mean(word_hit)) if len(word_hit) else 0,
        "flashes on singing %": round(100 * np.mean(on_singing)) if on_singing else 0,
        "stem onsets": len(stem_onsets),
        "onsets flashed %": round(100 * np.mean(onset_hit)) if onset_hit else 0,
        "flashes on an onset %": round(100 * np.mean(flash_sync)) if flash_sync else 0,
        "voice flashes/s": round(len(flashes) / dur, 2),
        "beat flashes/s": round(beat_flashes / dur, 2),
        "longest lit s": round(longest(voice, t) / 1000, 1),
    }


def longest(mask, t):
    best = cur = 0.0
    for i in range(1, len(mask)):
        cur = cur + (t[i] - t[i - 1]) if mask[i] else 0.0
        best = max(best, cur)
    return best


if __name__ == "__main__":
    d = sys.argv[1]
    names = sorted(f[:-len(".glyph.csv")] for f in os.listdir(d) if f.endswith(".glyph.csv"))
    pick = sys.argv[2:]
    results = []
    for n in names:
        for f in sorted(os.listdir(d)):
            if f.startswith(n + ".glyph") and f.endswith(".csv") and (not pick or any(p in f for p in pick)):
                results.append(score(d, n, f[len(n):]))
    keys = list(results[0].keys())
    print(" | ".join(keys))
    for r in results:
        print(" | ".join(str(r[k]) for k in keys))
