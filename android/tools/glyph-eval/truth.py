"""Ground truth for all three Glyph zones: when words, beats and instrument notes start.

usage: truth.py <dir> [name ...]
Needs <name>.mix.wav and <name>.vocals.wav (separate.py); uses <name>.words.json when present.
Writes <name>.truth.json: {"words": [ms], "vocal": [ms], "beats": [ms], "drums": [ms], "notes": [ms],
"sung": [[a, b]], "bpm": float, "pulse": float}.

- words: Whisper word starts (transcribe.py already threw out the invented ones).
- vocal: rises of the vocal stem into singing, for songs Whisper cannot transcribe.
- beats: the song's beat grid, from a dynamic-programming beat tracker (Ellis 2007) on the onset
  strength of the whole mix, so a song with no drums still has beats (strums, bass, piano). "pulse"
  is how clear the tempo is (autocorrelation peak over its surroundings); near 1 means no steady beat.
- drums / notes: the instrumental stem (mix minus vocals) split by harmonic/percussive median
  filtering (Fitzgerald 2010): a drum is a vertical line in the spectrogram, a held note a
  horizontal one. Onsets of the percussive part are beats, onsets of the harmonic part are notes.
- sung: spans where the vocal stem carries singing (for "lit while nobody sings").
"""
import json, os, sys, wave
import numpy as np
from numpy.lib.stride_tricks import sliding_window_view

SR, N, HOP = 44100, 2048, 512
MED = 17


def read(path):
    with wave.open(path) as w:
        x = np.frombuffer(w.readframes(w.getnframes()), dtype="<i2").reshape(-1, 2).astype(np.float32) / 32768
    return x.mean(axis=1)


def stft_mag(x):
    xp = np.pad(x, (N // 2, N // 2))
    frames = sliding_window_view(xp, N)[::HOP]
    win = np.hanning(N).astype(np.float32)
    return np.abs(np.fft.rfft(frames * win, axis=1)).T.astype(np.float32)  # [F, T], frame i centred at i*HOP


def median_time(S):
    pad = np.pad(S, ((0, 0), (MED // 2, MED // 2)), mode="edge")
    out = np.empty_like(S)
    for a in range(0, S.shape[1], 1500):
        b = min(S.shape[1], a + 1500)
        out[:, a:b] = np.median(sliding_window_view(pad[:, a:b + MED - 1], MED, axis=1), axis=-1)
    return out


def median_freq(S):
    pad = np.pad(S, ((MED // 2, MED // 2), (0, 0)), mode="edge")
    out = np.empty_like(S)
    for a in range(0, S.shape[1], 1500):
        b = min(S.shape[1], a + 1500)
        out[:, a:b] = np.median(sliding_window_view(pad[:, a:b], MED, axis=0), axis=-1)
    return out


def onsets(S, lo_hz, hi_hz, k=1.5, gap_ms=70, floor_db=-60):
    """Peaks of log spectral flux in a band: above a moving median + k * moving MAD."""
    f = np.arange(S.shape[0]) * SR / N
    band = (f >= lo_hz) & (f <= hi_hz)
    L = 20 * np.log10(S[band] + 1e-6)
    L = np.maximum(L, L.max() + floor_db)
    flux = np.zeros(L.shape[1])
    flux[2:] = np.maximum(0, L[:, 2:] - L[:, :-2]).mean(axis=0)
    w = 87  # ~1 s either side
    pad = np.pad(flux, (w, w), mode="edge")
    win = sliding_window_view(pad, 2 * w + 1)
    med = np.median(win, axis=1)
    mad = np.median(np.abs(win - med[:, None]), axis=1)
    thr = med + k * 1.4826 * mad + 0.5
    out = []
    for i in range(3, len(flux) - 3):
        if flux[i] > thr[i] and flux[i] == flux[i - 3:i + 4].max():
            t = i * HOP * 1000 / SR
            if not out or t - out[-1] >= gap_ms:
                out.append(t)
    return out


def onset_envelope(S):
    """Onset strength per frame: positive log-magnitude rise summed over 40 log-spaced bands."""
    f = np.arange(S.shape[0]) * SR / N
    edges = np.geomspace(40, 12000, 41)
    bands = np.stack([S[(f >= a) & (f < b)].sum(axis=0) for a, b in zip(edges[:-1], edges[1:])])
    L = 20 * np.log10(bands + 1e-5)
    L = np.maximum(L, L.max() - 80)
    env = np.zeros(L.shape[1])
    env[1:] = np.maximum(0, L[:, 1:] - L[:, :-1]).mean(axis=0)
    env -= np.convolve(env, np.ones(87) / 87, mode="same")  # take out the slow loudness drift
    env = np.maximum(env, 0)
    return env / (env.std() + 1e-9)


def tempo(env, fps=SR / HOP):
    """Beat period in frames. A comb over the autocorrelation: the real beat repeats at 2, 3 and 4
    periods too, which a syncopated or triplet feel (2:3, 3:4 of the beat) does not, so the comb
    picks the beat where the plain autocorrelation peak often picked the feel. A half period counts
    a little, and a broad preference around 120 bpm breaks octave ties. Checked against published
    tempos (songbpm, Shazam, Tunebat): 11 of 11 reference songs on their tempo or its half."""
    e = env - env.mean()
    maxlag = int(fps * 60 / 60 * 4) + 2
    ac = np.concatenate([[1.0], np.array([np.dot(e[:-l], e[l:]) for l in range(1, maxlag)]) / len(e)])

    def acf(l):
        i = int(l)
        f = l - i
        return ac[i] * (1 - f) + ac[i + 1] * f

    best = None
    for bpm in np.arange(60, 200.5, 0.5):
        L = fps * 60 / bpm
        sc = (sum(acf(k * L) for k in (1, 2, 3, 4)) / 4 + 0.5 * acf(L / 2)) * np.exp(-0.5 * np.log2(bpm / 120) ** 2)
        if best is None or sc > best[0]:
            best = (sc, bpm, L)
    pulse = float(acf(best[2]) / (np.median(np.abs(ac[1:])) + 1e-9))
    return best[2], best[1], pulse


def beat_track(env, fps=SR / HOP, tightness=100):
    period_f, bpm, pulse = tempo(env, fps)
    period = int(round(period_f))
    # Dynamic programming: each beat = onset strength + best earlier beat about a period back
    n = len(env)
    score = env.copy()
    back = -np.ones(n, dtype=int)
    window = np.arange(-2 * period, -period // 2 + 1)
    penalty = -tightness * np.log(-window / period) ** 2
    for t in range(n):
        idx = t + window
        ok = idx >= 0
        if not ok.any():
            continue
        cand = score[idx[ok]] + penalty[ok]
        j = int(np.argmax(cand))
        if cand[j] > 0:
            score[t] = env[t] + cand[j]
            back[t] = idx[ok][j]
    # Start from the best-scoring frame in the last period, walk back
    t = int(np.argmax(score[-period:])) + n - period
    beats = []
    while t >= 0:
        beats.append(t)
        t = back[t]
    beats = np.array(beats[::-1])
    # Drop the run-in/run-out where the song is quiet
    strong = env[beats] > 0.1 * np.median(env[beats]) if len(beats) else beats
    return [float(b * 1000 / fps) for b in beats[strong]], float(bpm), pulse


def sung_spans(v):
    hop = 441
    db = 10 * np.log10(np.array([np.mean(v[i:i + hop * 3] ** 2) for i in range(0, len(v) - hop * 3, hop)]) + 1e-12)
    on = (db > np.percentile(db, 95) - 28) & (db > -48)
    spans, start = [], None
    for i, s in enumerate(on):
        if s and start is None:
            start = i
        if not s and start is not None:
            if i - start >= 8:
                spans.append([int(start) * 10, int(i) * 10])
            start = None
    merged = []
    for a, b in spans:  # bridge breaths
        if merged and a - merged[-1][1] < 250:
            merged[-1][1] = b
        else:
            merged.append([a, b])
    return merged, db, on


def main(d, name):
    mix, voc = read(os.path.join(d, name + ".mix.wav")), read(os.path.join(d, name + ".vocals.wav"))
    inst = mix - voc
    S = stft_mag(inst)
    H, P = median_time(S), median_freq(S)
    Mh = H ** 2 / (H ** 2 + P ** 2 + 1e-12)
    drums = onsets(S * (1 - Mh), 30, 12000, k=2.0)
    beats, bpm, pulse = beat_track(onset_envelope(stft_mag(mix)))
    notes = onsets(S * Mh, 60, 5000, k=2.0, gap_ms=90)
    sung, db, on = sung_spans(voc)
    # Syllables: spectral-flux onsets of the vocal stem, kept where the voice is really singing and
    # loud enough in the mix to be heard (UVR leaves faint instrument bleed in the stem)
    Sv = stft_mag(voc)
    Sm = stft_mag(mix)
    vdb = 10 * np.log10((Sv ** 2).sum(axis=0) + 1e-9)
    mdb = 10 * np.log10((Sm ** 2).sum(axis=0) + 1e-9)
    ref = np.percentile(vdb, 95)
    vocal = []
    for t in onsets(Sv, 150, 8000, k=1.5, gap_ms=80):
        i = int(round(t * SR / 1000 / HOP))
        j = slice(i, min(len(vdb), i + 6))  # the 70 ms after the onset
        if vdb[j].max() > ref - 30 and (vdb[j] - mdb[j]).max() > -12:
            vocal.append(round(t))
    wpath = os.path.join(d, name + ".words.json")
    words = [w["start"] * 1000 for w in json.load(open(wpath, encoding="utf-8"))["words"]] if os.path.exists(wpath) else []
    out = {"words": [round(w) for w in words], "vocal": vocal, "beats": [round(t) for t in beats], "drums": [round(t) for t in drums],
           "bpm": round(bpm, 1), "pulse": round(pulse, 2), "notes": [round(t) for t in notes], "sung": sung}
    json.dump(out, open(os.path.join(d, name + ".truth.json"), "w"))
    dur = len(mix) / SR
    print(f"{name}: {len(words)} words, {len(vocal)} vocal rises, {len(beats)} beats ({bpm:.0f} bpm, pulse {pulse:.1f}), {len(drums)} drum hits, "
          f"{len(notes)} notes ({len(notes) / dur:.1f}/s), sung {sum(b - a for a, b in sung) / 1000 / dur:.0%}")


if __name__ == "__main__":
    d = sys.argv[1]
    names = sys.argv[2:] or sorted(f[:-len(".mix.wav")] for f in os.listdir(d) if f.endswith(".mix.wav"))
    for n in names:
        main(d, n)
