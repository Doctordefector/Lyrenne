"""Experiment: a sharper candidate input for the classifier, computed in Python, to measure what the
app's 150 features leave on the table before porting anything to Kotlin.

usage: melfeat.py <dir> [--jobs N] [name ...]
Same framing as SpectralAnalyzer (2048-point Hann FFT every 512 samples, hop i = samples
[i*512, i*512+2048), mid = (L+R)/2, side = (L-R)/2), so hop i lines up with <name>.feat.bin row i
and the truth. Per hop, MEL bands from 40 Hz to 16 kHz for the mid and for the side:
  level  log energy minus its own ~3 s moving average (loudness-independent)
  rise   positive log rise over 2 hops (~23 ms), the flux the onsets live in
Writes <name>.mel.bin: little-endian float32, 4 * MEL per hop. Phone cost would be about the
app's: the FFT is already there; this is MEL weighted sums of its bins and a few subtractions.
"""
import os, sys
from multiprocessing import Pool
import numpy as np
import soundfile as sf
from numpy.lib.stride_tricks import sliding_window_view

SR, N, HOP = 44100, 2048, 512
MEL = int(os.environ.get("MEL", "40"))


def mel_filters(n_mel, lo=40.0, hi=16000.0):
    m = lambda f: 2595 * np.log10(1 + f / 700)
    inv = lambda x: 700 * (10 ** (x / 2595) - 1)
    edges = inv(np.linspace(m(lo), m(hi), n_mel + 2))
    f = np.arange(N // 2 + 1) * SR / N
    W = np.zeros((n_mel, len(f)), np.float32)
    for i in range(n_mel):
        a, c, b = edges[i], edges[i + 1], edges[i + 2]
        W[i] = np.clip(np.minimum((f - a) / (c - a), (b - f) / (b - c)), 0, None)
    return W / (W.sum(axis=1, keepdims=True) + 1e-9)


FB = mel_filters(MEL)
WIN = np.hanning(N).astype(np.float32)


def bands(x):
    frames = sliding_window_view(x, N)[::HOP]
    out = np.empty((len(frames), MEL), np.float32)
    for a in range(0, len(frames), 4000):
        P = np.abs(np.fft.rfft(frames[a:a + 4000] * WIN, axis=1)) ** 2
        out[a:a + 4000] = 10 * np.log10(P @ FB.T + 1e-10)
    return np.maximum(out, -100)


def describe(L):
    k = 258  # ~3 s
    c = np.cumsum(np.pad(L, ((k, 0), (0, 0)), mode="edge"), axis=0)
    avg = (c[k:] - c[:-k]) / k
    level = (L - avg) / 10
    rise = np.zeros_like(L)
    rise[2:] = np.maximum(0, L[2:] - L[:-2]) / 6
    return level, rise


def one(args):
    d, name = args
    out = os.path.join(d, name + ".mel.bin")
    if os.path.exists(out):
        return name + ": kept"
    x, sr = sf.read(os.path.join(d, name + ".mix.wav"), dtype="float32", always_2d=True)
    mid, side = (x[:, 0] + x[:, 1]) / 2, (x[:, 0] - x[:, 1]) / 2
    lm, rm = describe(bands(mid))
    ls, rs = describe(bands(side))
    F = np.concatenate([lm, rm, ls, rs], axis=1).astype("<f4")
    n_app = os.path.getsize(os.path.join(d, name + ".feat.bin")) // (150 * 4)
    F = F[:n_app] if len(F) >= n_app else np.pad(F, ((0, n_app - len(F)), (0, 0)), mode="edge")
    F.tofile(out)
    return f"{name}: {len(F)} hops"


if __name__ == "__main__":
    d = sys.argv[1]
    a = sys.argv[2:]
    jobs = int(a[a.index("--jobs") + 1]) if "--jobs" in a else 12
    names = [x for i, x in enumerate(a) if not x.startswith("--") and (i == 0 or a[i - 1] != "--jobs")]
    names = names or sorted(f[:-len(".mix.wav")] for f in os.listdir(d) if f.endswith(".mix.wav"))
    with Pool(jobs, maxtasksperchild=1) as p:
        for k, line in enumerate(p.imap_unordered(one, [(d, n) for n in names])):
            if k % 50 == 0:
                print(f"[{k + 1}/{len(names)}] {line}", flush=True)
