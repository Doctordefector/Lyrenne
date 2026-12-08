"""Trains the sound classifier behind the three Glyph lights: voice, drum hit, instrument note.

usage: train.py <dir> [--holdout a,b,c] [--out model.bin]

Inputs are the app's own per-hop features (GlyphEval writes <name>.feat.bin from the real
SpectralAnalyzer), stacked over a few hops around each one. Targets come from <name>.truth.json
(truth.py): vocal-stem onsets, percussive onsets and harmonic onsets of the instrumental stem,
each as a soft bump about 15 ms wide. A small MLP (numpy only, Adam) learns them.

With --holdout, those songs and every remix that borrows their voice or band are kept out of
training and the network is scored on them: per class, how many of its flashes land on a real
onset of that class (precision), how many onsets get one (recall), against the old hand-made
detectors and against flashes thrown at random. Without --holdout it trains on everything and
writes the model the app ships (--out).
"""
import json, os, struct, sys
import numpy as np

SR, HOP, N = 44100, 512, 2048
FEATURES = 150
# Hops around the one classified (11.6 ms each); +4 is 46 ms of lookahead, which the sink
# always has: decoded audio reaches it at least the AudioTrack buffer (250 ms+) before it plays
CONTEXT = tuple(int(c) for c in os.environ.get("CTX", "-8,-6,-4,-3,-2,-1,0,1,2,3,4").split(","))
HIDDEN = int(os.environ.get("HID", "48"))
HIDDEN2 = int(os.environ.get("HID2", "24"))
CLASSES = ("vocal", "drums", "notes", "sung")
SIGMA_MS = 15.0
TOL_MS = 50.0


def hop_ms(i):
    return (i * HOP + N / 2) * 1000 / SR


def load(d, name):
    raw = np.fromfile(os.path.join(d, name + ".feat.bin"), dtype="<f4")
    X = raw.reshape(-1, FEATURES)
    truth = json.load(open(os.path.join(d, name + ".truth.json")))
    t = hop_ms(np.arange(len(X)))
    Y = np.zeros((len(X), len(CLASSES)), np.float32)
    for a, b in truth["sung"]:
        Y[(t >= a) & (t < b), 3] = 1
    for c, key in enumerate(CLASSES[:3]):
        for e in truth[key]:
            i = int(round((e * SR / 1000 - N / 2) / HOP))
            for j in range(max(0, i - 3), min(len(X), i + 4)):
                Y[j, c] = max(Y[j, c], np.exp(-0.5 * ((t[j] - e) / SIGMA_MS) ** 2))
    return X, Y, truth


def stack(X):
    a, b = -min(CONTEXT), max(CONTEXT)
    pad = np.pad(X, ((a, b), (0, 0)), mode="edge")
    return np.concatenate([pad[a + o:a + o + len(X)] for o in CONTEXT], axis=1).astype(np.float32)


class MLP:
    """n_in -> HIDDEN (relu) -> HIDDEN2 (relu) -> classes (sigmoid)."""

    def __init__(self, n_in, rnd):
        def he(i, o):
            return (rnd.standard_normal((i, o)) * np.sqrt(2 / i)).astype(np.float32)
        self.W1, self.b1 = he(n_in, HIDDEN), np.zeros(HIDDEN, np.float32)
        self.W2, self.b2 = he(HIDDEN, HIDDEN2), np.zeros(HIDDEN2, np.float32)
        self.W3, self.b3 = he(HIDDEN2, len(CLASSES)) * 0.5, np.full(len(CLASSES), -3.0, np.float32)
        self.params = [self.W1, self.b1, self.W2, self.b2, self.W3, self.b3]
        self.m = [np.zeros_like(p) for p in self.params]
        self.v = [np.zeros_like(p) for p in self.params]
        self.step = 0

    def forward(self, X):
        h1 = np.maximum(0, X @ self.W1 + self.b1)
        h2 = np.maximum(0, h1 @ self.W2 + self.b2)
        return (h1, h2), 1 / (1 + np.exp(-(h2 @ self.W3 + self.b3)))

    def train_batch(self, X, Y, pos_weight, lr=1e-3, l2=1e-4):
        (h1, h2), p = self.forward(X)
        w = 1 + (pos_weight - 1) * Y  # onsets are rare: weight them up
        w[:, 3] = 1  # singing is not rare
        g3 = (p - Y) * w / len(X)
        g2 = (g3 @ self.W3.T) * (h2 > 0)
        g1 = (g2 @ self.W2.T) * (h1 > 0)
        grads = (X.T @ g1 + l2 * self.W1, g1.sum(0), h1.T @ g2 + l2 * self.W2, g2.sum(0), h2.T @ g3 + l2 * self.W3, g3.sum(0))
        self.step += 1
        for i, (p_, gr) in enumerate(zip(self.params, grads)):
            self.m[i] = 0.9 * self.m[i] + 0.1 * gr
            self.v[i] = 0.999 * self.v[i] + 0.001 * gr * gr
            mh = self.m[i] / (1 - 0.9 ** self.step)
            vh = self.v[i] / (1 - 0.999 ** self.step)
            p_ -= lr * mh / (np.sqrt(vh) + 1e-8)


def peaks(p, thr, refractory_ms=110):
    out, last = [], -1e9
    for i in range(2, len(p) - 2):
        if p[i] >= thr and p[i] == p[i - 2:i + 3].max() and hop_ms(i) - last >= refractory_ms:
            out.append(hop_ms(i)); last = hop_ms(i)
    return np.array(out)


def pr(flash, events, tol=TOL_MS):
    events = np.asarray(events, float)
    if len(flash) == 0 or len(events) == 0:
        return 0.0, 0.0
    return (np.mean([np.min(np.abs(events - f)) <= tol for f in flash]),
            np.mean([np.min(np.abs(flash - e)) <= tol for e in events]))


def chance(events, dur_ms, tol=TOL_MS):
    """Share of random instants within tol of an event: what a flash at random scores."""
    grid = np.arange(0, dur_ms, 5.0)
    ev = np.sort(np.asarray(events, float))
    if len(ev) == 0:
        return 0.0
    idx = np.clip(np.searchsorted(ev, grid), 1, len(ev) - 1)
    d = np.minimum(np.abs(ev[idx] - grid), np.abs(ev[idx - 1] - grid))
    return float(np.mean(d <= tol))


def save(model, mu, sd, path):
    # Normalisation folded into the first layer: (x - mu) / sd @ W1 = x @ (W1 / sd) - (mu / sd) @ W1
    W1 = model.W1 / sd[:, None]
    b1 = model.b1 - (mu / sd) @ model.W1
    with open(path, "wb") as f:
        f.write(struct.pack("<6i", 2, FEATURES, len(CONTEXT), HIDDEN, HIDDEN2, len(CLASSES)))
        f.write(struct.pack(f"<{len(CONTEXT)}i", *CONTEXT))
        for a in (W1, b1, model.W2, model.b2, model.W3, model.b3):
            f.write(a.astype("<f4").tobytes())


def main():
    d = sys.argv[1]
    args = sys.argv[2:]
    hold = args[args.index("--holdout") + 1].split(",") if "--holdout" in args else []
    out = args[args.index("--out") + 1] if "--out" in args else None
    names = sorted(f[:-len(".feat.bin")] for f in os.listdir(d)
                   if f.endswith(".feat.bin") and os.path.exists(os.path.join(d, f[:-len(".feat.bin")] + ".truth.json")))
    train = [n for n in names if not any(h in n.split("+") for h in hold)]
    test = [n for n in names if n in hold]
    rnd = np.random.default_rng(3)
    Xs, Ys = [], []
    for n in train:
        X, Y, _ = load(d, n)
        S = stack(X)
        keep = (Y[:, :3].max(1) > 0.01) | (rnd.random(len(X)) < 0.3)
        Xs.append(S[keep]); Ys.append(Y[keep])
    X = np.concatenate(Xs); Y = np.concatenate(Ys)
    mu, sd = X.mean(0), X.std(0) + 1e-3
    Xn = ((X - mu) / sd).astype(np.float32)
    print(f"training on {len(train)} clips, {len(X)} hops, positives {np.round((Y > 0.5).mean(0) * 100, 1)}%")
    model = MLP(Xn.shape[1], rnd)
    for epoch in range(int(os.environ.get("EPOCHS", "16"))):
        order = rnd.permutation(len(Xn))
        lr = 2e-3 if epoch < 8 else 5e-4
        for a in range(0, len(order), 512):
            b = order[a:a + 512]
            model.train_batch(Xn[b], Y[b], pos_weight=6.0, lr=lr)
        _, p = model.forward(Xn[:200000])
        Yt = Y[:200000]
        loss = -np.mean(Yt * np.log(p + 1e-7) + (1 - Yt) * np.log(1 - p + 1e-7))
        print(f"  epoch {epoch + 1}: loss {loss:.4f}")
    for n in test:
        X, Y, truth = load(d, n)
        _, p = model.forward(((stack(X) - mu) / sd).astype(np.float32))
        dur = hop_ms(len(X))
        print(f"\n{n} (held out)")
        sung = Y[:, 3] > 0.5
        act = p[:, 3] > 0.5
        print(f"  sung   frames right {np.mean(sung == act):.0%} (singing {sung.mean():.0%}; lit while singing {act[sung].mean() if sung.any() else 0:.0%}, lit while not {act[~sung].mean() if (~sung).any() else 0:.0%})")
        for c, key in enumerate(CLASSES[:3]):
            ev = truth[key]
            if len(ev) < 10:
                print(f"  {key:6s} too few events ({len(ev)})"); continue
            best = None
            for thr in (0.3, 0.4, 0.5, 0.6, 0.7, 0.8):
                q = p[:, c] * (p[:, 3] > 0.5) if key == "vocal" else p[:, c]
                f = peaks(q, thr)
                P, R = pr(f, ev)
                F = 2 * P * R / (P + R + 1e-9)
                if best is None or F > best[0]:
                    best = (F, thr, P, R, len(f) / dur * 1000)
            ch = chance(ev, dur)
            print(f"  {key:6s} best thr {best[1]}: precision {best[2]:.0%} (random {ch:.0%}), recall {best[3]:.0%}, "
                  f"{best[4]:.1f} flashes/s, {len(ev) / dur * 1000:.1f} events/s")
    if out:
        save(model, mu, sd, out)
        print("wrote", out)


if __name__ == "__main__":
    main()
