"""Scores the three Glyph lights against the ground truth (truth.py).

usage: score.py <dir> [name ...]
Reads <name>.glyph.csv (audio only) and <name>.glyph-lyrics.csv (with synced lyrics), written by
GlyphEval, and <name>.truth.json. A flash is a light going from dark to lit. For each light:

- beat: share of flashes within 70 ms of the beat grid (a half-time beat counts), flashes per
  minute against the song's tempo, and the tempo the light settled on;
- words: share of flashes within 70 ms of a vocal onset in the vocal stem, share of Whisper's
  words that got a flash within 150 ms, and share of flashes while nobody sings;
- notes: share of flashes within 70 ms of a harmonic onset in the instruments.

"random" is what flashes thrown at random instants would score, for scale.
"""
import csv, json, os, sys
import numpy as np

TOL = 70.0


def flashes(rows, col):
    lit = np.array([float(r[col]) > 0 for r in rows])
    t = np.array([float(r["t_ms"]) for r in rows])
    return t[1:][lit[1:] & ~lit[:-1]]


def near(a, b, tol):
    b = np.sort(np.asarray(b, float))
    if len(a) == 0 or len(b) == 0:
        return np.zeros(len(a), bool)
    i = np.clip(np.searchsorted(b, a), 1, len(b) - 1)
    return np.minimum(np.abs(b[i] - a), np.abs(b[i - 1] - a)) <= tol


def chance(events, dur, tol=TOL):
    grid = np.arange(0, dur, 5.0)
    return float(near(grid, events, tol).mean()) if len(events) else 0.0


def pct(x):
    return f"{100 * x:3.0f}%"


def score(d, name, suffix):
    path = os.path.join(d, name + suffix)
    if not os.path.exists(path):
        return None
    rows = list(csv.DictReader(open(path)))
    truth = json.load(open(os.path.join(d, name + ".truth.json")))
    dur = float(rows[-1]["t_ms"])
    out = {"song": name + (" +lyrics" if "lyrics" in suffix else "")}
    b = flashes(rows, "beat")
    grid = np.array(truth["beats"], float)
    half = (grid[:-1] + grid[1:]) / 2 if len(grid) > 1 else grid
    on = near(b, grid, TOL)
    out["beat on grid"] = f"{pct(on.mean() if len(b) else 0)} (random {pct(chance(grid, dur))})"
    settled = [int(r["bpm"]) for r in rows[len(rows) // 2:] if int(r["bpm"]) > 0]
    out["beat/min"] = f"{len(b) / dur * 60000:.0f} (song {truth['bpm']:.0f}, light settled {np.median(settled) if settled else 0:.0f})"
    w = flashes(rows, "words")
    vocal = truth["vocal"]
    sung = truth["sung"]
    in_sung = np.array([any(a - 150 <= x <= e + 150 for a, e in sung) for x in w]) if len(w) else np.array([])
    if len(vocal) >= 10:
        out["words on a vocal onset"] = f"{pct(near(w, vocal, TOL).mean() if len(w) else 0)} (random {pct(chance(vocal, dur))})"
        words = np.array(truth["words"], float)
        out["whisper words flashed"] = pct(near(words, w, 150).mean()) if len(words) and len(w) else "-"
        out["words while silent"] = pct((~in_sung).mean()) if len(w) else "-"
    else:
        out["words on a vocal onset"] = f"no singing: {len(w)} flashes"
        out["whisper words flashed"] = "-"
        out["words while silent"] = "-"
    n = flashes(rows, "notes")
    notes = truth["notes"]
    out["notes on a note"] = f"{pct(near(n, notes, TOL).mean() if len(n) else 0)} (random {pct(chance(notes, dur))}), {len(n) / dur * 1000:.1f}/s"
    return out


if __name__ == "__main__":
    d = sys.argv[1]
    names = sys.argv[2:] or sorted(f[:-len(".glyph.csv")] for f in os.listdir(d) if f.endswith(".glyph.csv"))
    results = [r for n in names for s in (".glyph.csv", ".glyph-lyrics.csv") if (r := score(d, n, s))]
    keys = list(results[0].keys())
    print(" | ".join(keys))
    for r in results:
        print(" | ".join(str(r[k]) for k in keys))
