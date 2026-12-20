"""Scores every GlyphKeys tuning GlyphEval wrote (sweep.txt) by precision AND recall, per light.

usage: sweepscore.py <dir>
Reads <name>.glyph.csv (the default tuning) and <name>.glyph@<tag>.csv, with <name>.truth.json.
For the words and notes lights: precision (flashes within 70 ms of a real onset of their kind),
recall (onsets that got a flash within 70 ms), F1, flashes per second, and for words the share of
flashes while nobody sings. score.py reports precision only, which a light that rarely fires wins.
Prints the tunings sorted by words F1 + notes F1, averaged over songs.
"""
import csv, glob, json, os, sys
import numpy as np

TOL = 70.0


def flashes(t, lit):
    return t[1:][lit[1:] & ~lit[:-1]]


def near(a, b, tol=TOL):
    b = np.sort(np.asarray(b, float))
    if len(a) == 0 or len(b) == 0:
        return np.zeros(len(a), bool)
    i = np.clip(np.searchsorted(b, a), 1, len(b) - 1)
    return np.minimum(np.abs(b[i] - a), np.abs(b[i - 1] - a)) <= tol


def prf(f, ev):
    if len(ev) < 10:
        return None
    p = near(f, ev).mean() if len(f) else 0.0
    r = near(np.asarray(ev, float), f).mean() if len(f) else 0.0
    return p, r, 2 * p * r / (p + r + 1e-9)


def main(d):
    by_tag = {}
    for path in glob.glob(os.path.join(d, "*.glyph*.csv")):
        base = os.path.basename(path)
        if "lyrics" in base:
            continue
        name, rest = base.split(".glyph", 1)
        tag = rest[:-4].lstrip("@") or "default"
        truth = json.load(open(os.path.join(d, name + ".truth.json")))
        rows = list(csv.DictReader(open(path)))
        t = np.array([float(r["t_ms"]) for r in rows])
        dur = t[-1] / 1000
        w = flashes(t, np.array([float(r["words"]) > 0.9 for r in rows]))
        n = flashes(t, np.array([float(r["notes"]) > 0.9 for r in rows]))
        sung = truth["sung"]
        silent = float(np.mean([not any(a - 150 <= x <= b + 150 for a, b in sung) for x in w])) if len(w) else 0.0
        by_tag.setdefault(tag, []).append({"words": prf(w, truth["vocal"]), "notes": prf(n, truth["notes"]),
                                          "wps": len(w) / dur, "nps": len(n) / dur, "silent": silent})
    res = []
    for tag, songs in by_tag.items():
        m = lambda k, i: np.mean([s[k][i] for s in songs if s[k]])
        res.append((m("words", 2) + m("notes", 2), tag, m("words", 0), m("words", 1), m("words", 2), m("notes", 0), m("notes", 1),
                    m("notes", 2), np.mean([s["wps"] for s in songs]), np.mean([s["nps"] for s in songs]),
                    np.mean([s["silent"] for s in songs]), len(songs)))
    res.sort(reverse=True)
    print("tag | words P R F1 | notes P R F1 | words/s notes/s | words while silent")
    for r in res:
        print(f"{r[1]:14s} | {r[2]:.0%} {r[3]:.0%} {r[4]:.2f} | {r[5]:.0%} {r[6]:.0%} {r[7]:.2f} | {r[8]:.1f} {r[9]:.1f} | {r[10]:.0%}  ({r[11]} songs)")


if __name__ == "__main__":
    main(sys.argv[1])
