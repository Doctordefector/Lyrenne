"""Scores the beat light for every tuning GlyphEval wrote: share of beat flashes on the beat grid,
share of grid beats that got a flash, and on how many songs the tempo the light settled on (median
over the second half) is the song's, its half or its double, within 4%.

usage: beatscore.py <dir>
"""
import csv, glob, json, os, sys
import numpy as np


def near(a, b, tol=70):
    b = np.sort(np.asarray(b, float))
    if len(a) == 0 or len(b) < 2:
        return np.zeros(len(a), bool)
    i = np.clip(np.searchsorted(b, a), 1, len(b) - 1)
    return np.minimum(abs(b[i] - a), abs(b[i - 1] - a)) <= tol


res = {}
for p in glob.glob(os.path.join(sys.argv[1], "*.glyph*.csv")):
    base = os.path.basename(p)
    if "lyrics" in base:
        continue
    name, rest = base.split(".glyph", 1)
    tag = rest[:-4].lstrip("@") or "default"
    tr = json.load(open(os.path.join(sys.argv[1], name + ".truth.json")))
    rows = list(csv.DictReader(open(p)))
    t = np.array([float(r["t_ms"]) for r in rows])
    lit = np.array([float(r["beat"]) > 0.9 for r in rows])
    f = t[1:][lit[1:] & ~lit[:-1]]
    g = np.array(tr["beats"], float)
    if len(g) < 10:
        continue
    s = [int(r["bpm"]) for r in rows[len(rows) // 2:] if int(r["bpm"]) > 0]
    ok = bool(s) and min(abs(np.median(s) / tr["bpm"] - k) for k in (0.5, 1, 2)) < 0.04
    res.setdefault(tag, []).append((near(f, g).mean() if len(f) else 0, near(g, f).mean() if len(f) else 0, ok))
for tag, v in sorted(res.items()):
    v = np.array(v, float)
    print(f"{tag:10s} on grid {v[:, 0].mean():.0%}, beats caught {v[:, 1].mean():.0%}, tempo right {int(v[:, 2].sum())}/{len(v)}")
