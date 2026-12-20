"""Trains the sound classifier on the GPU from stem truth (truth4.py), in the app's model format.

usage: train4.py <dir> --holdout-file holdout.txt [--out model.bin] [--old shipped.bin]
Env: HID, HID2 (layer sizes; default 48/24 = the shipped size. Keep it there or smaller: the
phone runs this ~86 times a second while a Glyph reader is on, and it must stay a cheap gimmick), EPOCHS, CTX (hops around the classified one), BATCH.

Classes, in output order: vocal, drums, notes, sung (what the app reads today, indices 0-3), then
kick, hat, bass (new; the app ignores outputs past the fourth, so the file stays loadable). The
network is the same MLP SoundModel runs (features x context -> HID -> HID2 -> classes, relu,
sigmoid) and is written as model version 2 with the normalisation folded into the first layer.

Held-out songs (one name per line in the holdout file) are never trained on; remix4.py is run with
the same list as --exclude, so no remix carries them either. On them each class is scored as
train.py does (precision, recall, best F1 threshold, against random flashes), and with --old the
model the app ships now is scored on the same songs and the same truth, for a fair before/after.
"""
import json, os, struct, sys, time
import numpy as np
import torch

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from train import SR, HOP, N, hop_ms, peaks, pr, chance  # noqa: E402

# Which input: the app's analyzer features (default) or an experiment's (FEAT=.mel.bin, NFEAT=160).
# SONGS_ONLY=1 leaves the remixes out (the experiment features exist for songs only).
FEAT = os.environ.get("FEAT", ".feat.bin")
FEATURES = int(os.environ.get("NFEAT", "150"))

CLASSES = ("vocal", "drums", "notes", "sung", "kick", "hat", "bass")
CONTEXT = tuple(int(c) for c in os.environ.get("CTX", "-8,-6,-4,-3,-2,-1,0,1,2,3,4").split(","))
HIDDEN = int(os.environ.get("HID", "48"))
HIDDEN2 = int(os.environ.get("HID2", "24"))
SIGMA_MS = 15.0
dev = "cuda"


def drum_events(truth):
    """What the drums output (the app's beat light input) learns. DRUMS=all: every drum hit,
    hats too. DRUMS=nohat (default): kicks, and hits with no hat within 25 ms, so hats ticking two
    to four times a beat do not read as beats. DRUMS=kick: kicks only."""
    mode = os.environ.get("DRUMS", "nohat")
    if mode == "all":
        return truth["drums"]
    kick = truth.get("kick", [])
    if mode == "kick":
        return kick
    hat = np.sort(np.asarray(truth.get("hat", []), float))
    def hatty(t):
        if len(hat) == 0:
            return False
        i = np.searchsorted(hat, t)
        return any(0 <= j < len(hat) and abs(hat[j] - t) <= 25 for j in (i - 1, i))
    out = []
    for t in sorted(kick + [t for t in truth["drums"] if not hatty(t)]):
        if not out or t - out[-1] >= 50:
            out.append(t)
    return out


def labels(truth, n):
    truth = dict(truth, drums=drum_events(truth))
    t = hop_ms(np.arange(n))
    Y = np.zeros((n, len(CLASSES)), np.float32)
    for a, b in truth["sung"]:
        Y[(t >= a) & (t < b), 3] = 1
    for c, key in enumerate(CLASSES):
        if key == "sung":
            continue
        for e in truth.get(key, []):
            i = int(round((e * SR / 1000 - N / 2) / HOP))
            for j in range(max(0, i - 3), min(n, i + 4)):
                Y[j, c] = max(Y[j, c], np.exp(-0.5 * ((t[j] - e) / SIGMA_MS) ** 2))
    return Y


def load_set(d, names):
    Xs, Ys, starts, lens = [], [], [], []
    off = 0
    for n in names:
        X = np.fromfile(os.path.join(d, n + FEAT), dtype="<f4").reshape(-1, FEATURES)
        truth = json.load(open(os.path.join(d, n + ".truth.json")))
        Xs.append(X); Ys.append(labels(truth, len(X)))
        starts.append(off); lens.append(len(X)); off += len(X)
    return np.concatenate(Xs), np.concatenate(Ys), np.array(starts), np.array(lens)


class Net(torch.nn.Module):
    def __init__(self, n_in, n_out):
        super().__init__()
        self.l1 = torch.nn.Linear(n_in, HIDDEN)
        self.l2 = torch.nn.Linear(HIDDEN, HIDDEN2)
        self.l3 = torch.nn.Linear(HIDDEN2, n_out)
        torch.nn.init.constant_(self.l3.bias, -3.0)

    def forward(self, x):
        return self.l3(torch.relu(self.l2(torch.relu(self.l1(x)))))


def gather(X, idx, lo, hi):
    """Stacked context for hops idx, clamped to their own song's [lo, hi) (edge padding, as train.py)."""
    offs = torch.tensor(CONTEXT, device=X.device)
    j = (idx[:, None] + offs[None, :]).clamp(min=lo[:, None], max=hi[:, None] - 1)
    return X[j].reshape(len(idx), -1).float()


def save(net, mu, sd, path):
    W1 = net.l1.weight.detach().cpu().numpy().T  # [in, H]
    b1 = net.l1.bias.detach().cpu().numpy()
    W1f = W1 / sd[:, None]
    b1f = b1 - (mu / sd) @ W1
    with open(path, "wb") as f:
        f.write(struct.pack("<6i", 2, FEATURES, len(CONTEXT), HIDDEN, HIDDEN2, len(CLASSES)))
        f.write(struct.pack(f"<{len(CONTEXT)}i", *CONTEXT))
        for a in (W1f, b1f, net.l2.weight.detach().cpu().numpy().T, net.l2.bias.detach().cpu().numpy(),
                  net.l3.weight.detach().cpu().numpy().T, net.l3.bias.detach().cpu().numpy()):
            f.write(np.ascontiguousarray(a).astype("<f4").tobytes())


def read_model(path):
    """SoundModel version 2 -> a numpy forward over raw (un-normalised) stacked features."""
    b = open(path, "rb").read()
    v, feats, ctx, h1, h2, cl = struct.unpack_from("<6i", b, 0)
    o = 24
    context = struct.unpack_from(f"<{ctx}i", b, o); o += 4 * ctx
    def take(n):
        nonlocal o
        a = np.frombuffer(b, "<f4", n, o); o += 4 * n
        return a
    W1 = take(feats * ctx * h1).reshape(feats * ctx, h1); b1 = take(h1)
    W2 = take(h1 * h2).reshape(h1, h2); b2 = take(h2)
    W3 = take(h2 * cl).reshape(h2, cl); b3 = take(cl)
    def fwd(Xs):
        a = np.maximum(0, Xs @ W1 + b1)
        a = np.maximum(0, a @ W2 + b2)
        return 1 / (1 + np.exp(-(a @ W3 + b3)))
    return context, cl, fwd


def stack_np(X, context):
    a, b = -min(context), max(context)
    pad = np.pad(X, ((a, b), (0, 0)), mode="edge")
    return np.concatenate([pad[a + o:a + o + len(X)] for o in context], axis=1).astype(np.float32)


def score(p, truth, n, cls_names):
    """Per class: best-F1 threshold precision/recall against random; sung frame accuracy."""
    out = {}
    t = hop_ms(np.arange(n))
    dur = hop_ms(n)
    for c, key in enumerate(cls_names):
        if key == "sung":
            sung = np.zeros(n, bool)
            for a, b in truth["sung"]:
                sung[(t >= a) & (t < b)] = True
            act = p[:, c] > 0.5
            out[key] = {"acc": float(np.mean(sung == act))}
            continue
        ev = truth.get(key, [])
        if len(ev) < 10:
            continue
        best = None
        for thr in (0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8):
            f = peaks(p[:, c], thr)
            P, R = pr(f, ev)
            F = 2 * P * R / (P + R + 1e-9)
            if best is None or F > best[0]:
                best = (F, thr, P, R)
        out[key] = {"f1": best[0], "thr": best[1], "p": best[2], "r": best[3], "chance": chance(ev, dur)}
    return out


def summarize(label, scores):
    keys = [k for k in CLASSES if any(k in s for s in scores)]
    line = []
    for k in keys:
        rows = [s[k] for s in scores if k in s]
        if k == "sung":
            line.append(f"sung acc {np.mean([r['acc'] for r in rows]):.0%}")
        else:
            line.append(f"{k} P {np.mean([r['p'] for r in rows]):.0%} R {np.mean([r['r'] for r in rows]):.0%} "
                        f"F1 {np.mean([r['f1'] for r in rows]):.2f} (rand {np.mean([r['chance'] for r in rows]):.0%})")
    print(f"{label}:\n  " + "\n  ".join(line), flush=True)


def main():
    d = sys.argv[1]
    a = sys.argv[2:]
    hold = [l.strip() for l in open(a[a.index("--holdout-file") + 1], encoding="utf-8") if l.strip()]
    out = a[a.index("--out") + 1] if "--out" in a else None
    old = a[a.index("--old") + 1] if "--old" in a else None
    names = sorted(f[:-len(FEAT)] for f in os.listdir(d)
                   if f.endswith(FEAT) and os.path.exists(os.path.join(d, f[:-len(FEAT)] + ".truth.json")))
    if os.environ.get("SONGS_ONLY") == "1":
        names = [n for n in names if "+" not in n]
    hs = set(hold)
    train = [n for n in names if n not in hs]
    test = [n for n in names if n in hs]
    t0 = time.time()
    Xn, Yn, starts, lens = load_set(d, train)
    print(f"train {len(train)} clips, {len(Xn) / 1e6:.2f} M hops ({len(Xn) * HOP / SR / 3600:.1f} h of audio), "
          f"test {len(test)} songs; positives % {np.round((Yn > 0.5).mean(0) * 100, 1)}; load {time.time() - t0:.0f}s", flush=True)
    rnd = np.random.default_rng(3)
    sample = stack_np(Xn[rnd.choice(len(Xn), 200000, replace=False)], (0,))
    mu1, sd1 = sample.mean(0), sample.std(0) + 1e-3
    mu, sd = np.tile(mu1, len(CONTEXT)), np.tile(sd1, len(CONTEXT))
    X = torch.from_numpy((Xn - mu1) / sd1).to(dev, torch.float16)
    Y = torch.from_numpy(Yn).to(dev)
    song = np.repeat(np.arange(len(lens)), lens)
    lo = torch.from_numpy(starts[song]).to(dev)
    hi = torch.from_numpy(starts[song] + lens[song]).to(dev)
    del Xn
    net = Net(FEATURES * len(CONTEXT), len(CLASSES)).to(dev)
    epochs = int(os.environ.get("EPOCHS", "12"))
    batch = int(os.environ.get("BATCH", "8192"))
    steps = epochs * (len(X) // batch)
    opt = torch.optim.AdamW(net.parameters(), lr=2e-3, weight_decay=1e-4)
    sched = torch.optim.lr_scheduler.OneCycleLR(opt, max_lr=3e-3, total_steps=steps, pct_start=0.1)
    posw = torch.tensor([6.0, 6.0, 6.0, 1.0, 6.0, 6.0, 6.0], device=dev)
    step = 0
    for ep in range(epochs):
        perm = torch.randperm(len(X), device=dev)
        tot = 0.0
        for k in range(len(X) // batch):
            idx = perm[k * batch:(k + 1) * batch]
            xb = gather(X, idx, lo[idx], hi[idx])
            yb = Y[idx]
            z = net(xb)
            w = 1 + (posw - 1) * yb
            loss = torch.nn.functional.binary_cross_entropy_with_logits(z, yb, weight=w)
            opt.zero_grad(set_to_none=True)
            loss.backward()
            opt.step(); sched.step(); step += 1
            tot += loss.item() if k % 50 == 0 else 0
        print(f"  epoch {ep + 1}/{epochs}: loss {tot / max(1, (len(X) // batch) // 50):.4f}, {time.time() - t0:.0f}s", flush=True)
    net.eval()
    tmp = out or os.path.join(d, "model-candidate.bin")
    save(net, mu, sd, tmp)
    print(f"wrote {tmp} ({os.path.getsize(tmp) / 1024:.0f} KB, {sum(p.numel() for p in net.parameters())} weights)")
    # Score through the exported file, exactly what the app will load
    _, _, fwd_new = read_model(tmp)
    olds = read_model(old) if old else None
    new_s, old_s = [], []
    for n in test:
        Xt = np.fromfile(os.path.join(d, n + FEAT), dtype="<f4").reshape(-1, FEATURES)
        truth = json.load(open(os.path.join(d, n + ".truth.json")))
        truth["drums"] = drum_events(truth)
        new_s.append(score(fwd_new(stack_np(Xt, CONTEXT)), truth, len(Xt), CLASSES))
        if olds:
            ctx, cl, fwd = olds
            old_s.append(score(fwd(stack_np(Xt, ctx)), truth, len(Xt), CLASSES[:cl]))
    if old_s:
        summarize(f"OLD shipped model on {len(test)} held-out songs", old_s)
    summarize(f"NEW model on {len(test)} held-out songs", new_s)
    json.dump({"new": new_s, "old": old_s, "test": test}, open(os.path.join(d, "holdout-scores.json"), "w"))


if __name__ == "__main__":
    main()
