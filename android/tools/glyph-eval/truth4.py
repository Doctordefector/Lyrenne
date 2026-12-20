"""Ground truth from four Demucs stems (stems.py / remix4.py): each kind of sound from its own stem.

usage: truth4.py <dir> [--jobs N] [--force] [name ...]
Needs <name>.mix.wav and <name>.{vocals,drums,bass,other}.flac. Writes <name>.truth.json with the
keys truth.py writes (so train.py and score.py read it unchanged) plus the new ones:

  vocal  onsets of the vocal stem          drums  any drum hit (drum stem, plus kick and hat)
  notes  onsets of the other + bass stems  sung   spans where the voice is clearly heard
  kick   drum-stem onsets under 150 Hz     hat    drum-stem onsets over 5 kHz (hats, snare crack)
  bass   onsets of the bass stem           beats/bpm/pulse  as truth.py (beat tracker on the mix)

An onset only counts when its stem is loud enough against the whole mix right then to be heard
(the lights hear the mix, and a stem 25 dB under it is not something they can be asked to see).
"""
import json, os, sys
from multiprocessing import Pool
import numpy as np
import soundfile as sf

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from truth import SR, HOP, N, stft_mag, onsets, onset_envelope, beat_track  # noqa: E402

STEMS = ("vocals", "drums", "bass", "other")


def mono(path):
    x, sr = sf.read(path, dtype="float32", always_2d=True)
    assert sr == SR, path
    return x.mean(axis=1)


def band_db(S, lo, hi):
    f = np.arange(S.shape[0]) * SR / N
    return 10 * np.log10((S[(f >= lo) & (f <= hi)] ** 2).sum(axis=0) + 1e-9)


def audible(events, stem_db, mix_db, rel=-15.0, floor=-35.0):
    """Keep onsets whose stem, in the 70 ms after, is within rel dB of the mix and not far under
    the stem's own loud parts."""
    ref = np.percentile(stem_db, 95)
    out = []
    for t in events:
        i = int(round(t * SR / 1000 / HOP))
        j = slice(i, min(len(stem_db), i + 6))
        if j.start >= len(stem_db):
            continue
        if stem_db[j].max() > ref + floor and (stem_db[j] - mix_db[j]).max() > rel:
            out.append(round(t))
    return out


def merge(a, b, gap=60):
    out = []
    for t in sorted(a + b):
        if not out or t - out[-1] >= gap:
            out.append(t)
    return out


def sung_audible(v, mix, rel=-12.0):
    """truth.py's sung spans, but a 10 ms frame only counts while the voice is within rel dB of the
    whole mix: Demucs leaves faint instrument bleed in the vocal stem of instrumentals."""
    hop = 441
    n = (len(v) - hop * 3) // hop
    e = lambda x: 10 * np.log10(np.array([np.mean(x[i * hop:i * hop + hop * 3] ** 2) for i in range(n)]) + 1e-12)
    vdb, mdb = e(v), e(mix)
    on = (vdb > np.percentile(vdb, 95) - 28) & (vdb > -48) & (vdb - mdb > rel)
    spans, start = [], None
    for i, s_ in enumerate(np.append(on, False)):
        if s_ and start is None:
            start = i
        if not s_ and start is not None:
            if i - start >= 8:
                spans.append([start * 10, i * 10])
            start = None
    merged = []
    for a, b in spans:  # bridge breaths
        if merged and a - merged[-1][1] < 250:
            merged[-1][1] = b
        else:
            merged.append([a, b])
    return merged


def one(args):
    d, name, force = args
    path = os.path.join(d, name + ".truth.json")
    if os.path.exists(path) and not force:
        return f"{name}: kept"
    mix = mono(os.path.join(d, name + ".mix.wav"))
    st = {s: mono(os.path.join(d, f"{name}.{s}.flac")) for s in STEMS}
    Sm = stft_mag(mix)
    S = {s: stft_mag(x) for s, x in st.items()}
    mdb_full = band_db(Sm, 0, 22050)
    m = lambda lo, hi: band_db(Sm, lo, hi)
    vocal = audible(onsets(S["vocals"], 150, 8000, k=1.5, gap_ms=80), band_db(S["vocals"], 150, 8000), m(150, 8000), rel=-12, floor=-30)
    drums = audible(onsets(S["drums"], 30, 12000, k=2.0), band_db(S["drums"], 30, 12000), m(30, 12000))
    kick = audible(onsets(S["drums"], 30, 150, k=2.0, gap_ms=90), band_db(S["drums"], 30, 150), m(30, 150), rel=-10)
    hat = audible(onsets(S["drums"], 5000, 16000, k=2.0, gap_ms=60), band_db(S["drums"], 5000, 16000), m(5000, 16000), rel=-10)
    bass = audible(onsets(S["bass"], 30, 400, k=2.0, gap_ms=90), band_db(S["bass"], 30, 400), m(30, 400), rel=-10)
    other = audible(onsets(S["other"], 60, 5000, k=2.0, gap_ms=90), band_db(S["other"], 60, 5000), m(60, 5000))
    notes = merge(other, bass, gap=90)
    drums = merge(merge(drums, kick, gap=50), hat, gap=50)  # the broadband flux misses kicks under hats
    sung = sung_audible(st["vocals"], mix)
    # A song can be nearly silent in a stem (instrumental, a cappella): then no events at all
    if np.percentile(band_db(S["vocals"], 150, 8000) - mdb_full, 95) < -20:
        vocal, sung = [], []
    beats, bpm, pulse = beat_track(onset_envelope(Sm))
    out = {"words": [], "vocal": vocal, "beats": [round(t) for t in beats], "drums": drums, "bpm": round(bpm, 1),
           "pulse": round(pulse, 2), "notes": notes, "sung": sung, "kick": kick, "hat": hat, "bass": bass}
    wpath = os.path.join(d, name + ".words.json")
    if os.path.exists(wpath):
        out["words"] = [round(w["start"] * 1000) for w in json.load(open(wpath, encoding="utf-8"))["words"]]
    json.dump(out, open(path, "w"))
    dur = len(mix) / SR
    return (f"{name}: {len(vocal)} vocal, {len(drums)} drums ({len(kick)} kick, {len(hat)} hat), {len(bass)} bass, "
            f"{len(notes)} notes, {bpm:.0f} bpm, sung {sum(b - a for a, b in sung) / 1000 / dur:.0%}")


if __name__ == "__main__":
    d = sys.argv[1]
    args = sys.argv[2:]
    jobs = int(args[args.index("--jobs") + 1]) if "--jobs" in args else 12
    force = "--force" in args
    names = [a for i, a in enumerate(args) if not a.startswith("--") and (i == 0 or args[i - 1] != "--jobs")]
    names = names or sorted(f[:-len(".mix.wav")] for f in os.listdir(d)
                            if f.endswith(".mix.wav") and os.path.exists(os.path.join(d, f[:-len(".mix.wav")] + ".other.flac")))
    with Pool(jobs, maxtasksperchild=1) as p:  # fresh worker per song: nothing can pile up
        for k, line in enumerate(p.imap_unordered(one, [(d, n, force) for n in names])):
            print(f"[{k + 1}/{len(names)}] {line}", flush=True)
