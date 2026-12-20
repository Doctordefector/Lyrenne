"""Experiment: does a small recurrent net beat the MLP on the same features and truth?

usage: gru_exp.py <dir> --holdout-file holdout.txt [--out model.bin]
With --out the trained network is written as SoundModel version 3 (what the app runs) and the
held-out songs are scored through that file with a numpy copy of the app's forward pass, so the
numbers are the exported model's, not PyTorch's. A causal GRU over the app's per-hop features that answers for the hop LOOK hops back (the same
lookahead the MLP gets), so it could run live on the phone hop by hop. Scored with train4's
scorer on the held-out songs. Env: GH (GRU units, 32), LOOK (hops, 4), EPOCHS (8).
"""
import json, os, struct, sys, time
import numpy as np
import torch

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from train4 import CLASSES, FEATURES, labels, drum_events, score, summarize  # noqa: E402

GH = int(os.environ.get("GH", "32"))
LOOK = int(os.environ.get("LOOK", "4"))
SEQ = 512
dev = "cuda"


class Net(torch.nn.Module):
    def __init__(self):
        super().__init__()
        self.inp = torch.nn.Linear(FEATURES, GH)
        self.gru = torch.nn.GRU(GH, GH, batch_first=True)
        self.out = torch.nn.Linear(GH, len(CLASSES))
        torch.nn.init.constant_(self.out.bias, -3.0)

    def forward(self, x, h=None):
        y, h = self.gru(torch.relu(self.inp(x)), h)
        return self.out(y), h


def save(net, mu, sd, path):
    """SoundModel version 3: header <6i 3, features, lookahead, H (input layer), H (GRU), classes;
    then, little-endian float32, row-major with the input index first:
    Win [F, H] and bin [H] (normalisation folded in), Wih [H, 3H], bih [3H], Whh [H, 3H], bhh [3H]
    (gate order r, z, n as PyTorch), Wout [H, C], bout [C]."""
    g = lambda t: t.detach().float().cpu().numpy()
    Win = g(net.inp.weight).T  # [F, H]
    Winf = Win / sd[:, None]
    binf = g(net.inp.bias) - (mu / sd) @ Win
    with open(path, "wb") as f:
        f.write(struct.pack("<6i", 3, FEATURES, LOOK, GH, GH, len(CLASSES)))
        for a in (Winf, binf, g(net.gru.weight_ih_l0).T, g(net.gru.bias_ih_l0), g(net.gru.weight_hh_l0).T,
                  g(net.gru.bias_hh_l0), g(net.out.weight).T, g(net.out.bias)):
            f.write(np.ascontiguousarray(a).astype("<f4").tobytes())


def run_file(path, X):
    """The app's forward pass for a version 3 file, hop by hop, in numpy: probabilities for every
    hop, aligned to the hop they answer for (output t is hop t - lookahead)."""
    b = open(path, "rb").read()
    v, F, look, H, H2, C = struct.unpack_from("<6i", b, 0)
    o = 24
    def take(*shape):
        nonlocal o
        n = int(np.prod(shape)); a = np.frombuffer(b, "<f4", n, o).reshape(shape); o += 4 * n
        return a
    Win, bin_ = take(F, H), take(H)
    Wih, bih, Whh, bhh = take(H, 3 * H2), take(3 * H2), take(H2, 3 * H2), take(3 * H2)
    Wout, bout = take(H2, C), take(C)
    sig = lambda z: 1 / (1 + np.exp(-z))
    A = np.maximum(0, X @ Win + bin_)
    GI = A @ Wih + bih
    h = np.zeros(H2, np.float32)
    out = np.empty((len(X), C), np.float32)
    for t in range(len(X)):
        gh = h @ Whh + bhh
        r = sig(GI[t, :H2] + gh[:H2]); z = sig(GI[t, H2:2 * H2] + gh[H2:2 * H2])
        n = np.tanh(GI[t, 2 * H2:] + r * gh[2 * H2:])
        h = (1 - z) * n + z * h
        out[t] = sig(h @ Wout + bout)
    return np.concatenate([out[look:], np.repeat(out[-1:], look, 0)])


def main():
    d = sys.argv[1]
    a = sys.argv[2:]
    hold = {l.strip() for l in open(a[a.index("--holdout-file") + 1]) if l.strip()}
    names = sorted(f[:-9] for f in os.listdir(d) if f.endswith(".feat.bin") and os.path.exists(os.path.join(d, f[:-9] + ".truth.json")))
    train = [n for n in names if n not in hold]
    test = [n for n in names if n in hold]
    Xs, Ys = [], []
    for n in train:
        X = np.fromfile(os.path.join(d, n + ".feat.bin"), "<f4").reshape(-1, FEATURES)
        Y = labels(json.load(open(os.path.join(d, n + ".truth.json"))), len(X))
        # The output at hop t answers for hop t - LOOK
        Xs.append(X); Ys.append(np.concatenate([np.zeros((LOOK, Y.shape[1]), np.float32), Y[:-LOOK]]) if LOOK else Y)
    allX = np.concatenate(Xs)
    mu, sd = allX[::7].mean(0), allX[::7].std(0) + 1e-3
    del allX
    starts = []
    for i, X in enumerate(Xs):
        starts += [(i, s) for s in range(0, len(X) - SEQ, SEQ // 2)]
    Xg = [torch.from_numpy((X - mu) / sd).to(dev, torch.float16) for X in Xs]
    Yg = [torch.from_numpy(Y).to(dev) for Y in Ys]
    net = Net().to(dev)
    epochs = int(os.environ.get("EPOCHS", "8"))
    B = 64
    steps = epochs * (len(starts) // B)
    opt = torch.optim.AdamW(net.parameters(), lr=3e-3, weight_decay=1e-4)
    sched = torch.optim.lr_scheduler.OneCycleLR(opt, max_lr=3e-3, total_steps=steps, pct_start=0.1)
    posw = torch.tensor([6.0, 6.0, 6.0, 1.0, 6.0, 6.0, 6.0], device=dev)
    rnd = np.random.default_rng(3)
    t0 = time.time()
    print(f"GRU {GH} units, lookahead {LOOK}, {sum(p.numel() for p in net.parameters())} weights, {len(starts)} windows", flush=True)
    for ep in range(epochs):
        order = rnd.permutation(len(starts))
        for k in range(len(starts) // B):
            idx = [starts[j] for j in order[k * B:(k + 1) * B]]
            xb = torch.stack([Xg[i][s:s + SEQ] for i, s in idx]).float()
            yb = torch.stack([Yg[i][s:s + SEQ] for i, s in idx])
            z, _ = net(xb)
            w = 1 + (posw - 1) * yb
            loss = torch.nn.functional.binary_cross_entropy_with_logits(z[:, 32:], yb[:, 32:], weight=w[:, 32:])  # skip warm-up
            opt.zero_grad(set_to_none=True); loss.backward()
            torch.nn.utils.clip_grad_norm_(net.parameters(), 1.0)
            opt.step(); sched.step()
        print(f"  epoch {ep + 1}: loss {loss.item():.4f} {time.time() - t0:.0f}s", flush=True)
    net.eval()
    out_path = a[a.index("--out") + 1] if "--out" in a else None
    if out_path:
        save(net, mu, sd, out_path)
        print(f"wrote {out_path} ({os.path.getsize(out_path) / 1024:.0f} KB)", flush=True)
    res = []
    with torch.no_grad():
        for n in test:
            X = np.fromfile(os.path.join(d, n + ".feat.bin"), "<f4").reshape(-1, FEATURES)
            if out_path:
                p = run_file(out_path, X)
            else:
                z, _ = net(torch.from_numpy((X - mu) / sd).to(dev)[None].float())
                p = torch.sigmoid(z[0]).cpu().numpy()
                p = np.concatenate([p[LOOK:], np.repeat(p[-1:], LOOK, 0)])  # back onto the hop it answers for
            truth = json.load(open(os.path.join(d, n + ".truth.json")))
            truth["drums"] = drum_events(truth)
            res.append(score(p, truth, len(X), CLASSES))
    summarize(f"GRU on {len(test)} held-out songs", res)


if __name__ == "__main__":
    main()
