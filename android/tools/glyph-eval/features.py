"""Which analyzer measure carries which kind of sound: onsets picked from each feature column of
<name>.features.csv (GlyphEval) the way OnsetDetector picks them, matched against <name>.truth.json.

usage: features.py <dir> [name ...]
Per feature: flashes per second, and for each truth class the share of flashes landing within
70 ms of one of its events (precision) and the share of its events that got a flash (recall).
"""
import csv, json, os, sys
import numpy as np


def pick(x, k=2.5, ratio=1.8, floor=1.0, refractory=4):
    out, hist = [], []
    last = -99
    for i, v in enumerate(x):
        h = np.array(hist[-45:]) if hist else np.zeros(1)
        thr = max(h.mean() + k * h.std(), h.mean() * ratio, floor)
        hist.append(v)
        if v >= thr and i - last >= refractory:
            out.append(i); last = i
    return np.array(out, dtype=int)


def pr(flash_t, events, tol=70):
    events = np.asarray(events, dtype=float)
    if len(flash_t) == 0 or len(events) == 0:
        return 0.0, 0.0
    p = np.mean([np.min(np.abs(events - f)) <= tol for f in flash_t])
    r = np.mean([np.min(np.abs(flash_t - e)) <= tol for e in events])
    return p, r


if __name__ == "__main__":
    d = sys.argv[1]
    names = sys.argv[2:] or sorted(f[:-11] for f in os.listdir(d) if f.endswith(".truth.json"))
    for name in names:
        rows = list(csv.DictReader(open(os.path.join(d, name + ".features.csv"))))
        t = np.array([float(r["t_ms"]) for r in rows])
        truth = json.load(open(os.path.join(d, name + ".truth.json")))
        dur = (t[-1] - t[0]) / 1000
        classes = {k: truth[k] for k in ("words", "beats", "drums", "notes") if truth[k]}
        print(f"\n{name}  ({', '.join(f'{k} {len(v) / dur:.1f}/s' for k, v in classes.items())})")
        for col in ("lowFlux", "highFlux", "voiceFlux", "noteFlux", "sideNoteFlux", "bassNoteFlux"):
            x = np.array([float(r[col]) for r in rows])
            f = t[pick(x)]
            cells = " ".join(f"{k} {100 * p:3.0f}/{100 * r:3.0f}" for k, (p, r) in ((k, pr(f, v)) for k, v in classes.items()))
            print(f"  {col:13s} {len(f) / dur:4.1f}/s  {cells}")
