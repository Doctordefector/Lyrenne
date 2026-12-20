"""Training mixes from four stems: vocals, drums, bass and other each from a different song.

usage: remix4.py <dir> <per-song> [--seed S] [--exclude a,b,c] [--from I] [--limit N]
For each song, <per-song> clips of 60 s, each taking its vocals from that song and the drums, bass
and other stems from three other songs, at random levels (-6 to +3 dB). Sometimes a stem is left out
(no drums 15%, no vocals 10%, no bass 10%) so the classifier also meets drumless and instrumental
music. Writes "rmxNNNN+<voice>.mix.wav" (short: four song names overflow Windows paths) and its four stem
FLACs, so truth4.py treats it like a song; remixes.json says which songs each one took from.
--exclude keeps held-out songs out of every remix (train.py's holdout then needs no name check).
"""
import json, os, random, sys
import numpy as np
import soundfile as sf

SR, SECONDS = 44100, 60
STEMS = ("vocals", "drums", "bass", "other")


def window(d, name, stem, start):
    path = os.path.join(d, f"{name}.{stem}.flac")
    n = SECONDS * SR
    with sf.SoundFile(path) as f:
        a = max(0, min(start, f.frames - n))
        f.seek(a)
        x = f.read(n, dtype="float32")
    return np.pad(x, (0, n - len(x)))


def frames(d, name):
    return sf.info(os.path.join(d, f"{name}.vocals.flac")).frames


def main():
    d, per = sys.argv[1], int(sys.argv[2])
    args = sys.argv[3:]
    rnd = random.Random(int(args[args.index("--seed") + 1]) if "--seed" in args else 7)
    exclude = set(args[args.index("--exclude") + 1].split(",")) if "--exclude" in args else set()
    songs = sorted(f[:-len(".other.flac")] for f in os.listdir(d) if f.endswith(".other.flac") and "+" not in f)
    limit = int(args[args.index("--limit") + 1]) if "--limit" in args else None
    songs = [s for s in songs if s not in exclude]
    length = {s: frames(d, s) for s in songs}
    made = 0
    mpath = os.path.join(d, "remixes.json")
    manifest = json.load(open(mpath)) if os.path.exists(mpath) else {}
    k = len(manifest)
    voices = songs[int(args[args.index("--from") + 1]):] if "--from" in args else songs
    for voice in voices:
        if limit is not None and made >= limit:
            break
        for _ in range(per):
            others = rnd.sample([s for s in songs if s != voice], 3)
            parts = dict(zip(STEMS, [voice] + others))
            k += 1
            name = f"rmx{k:04d}+{voice[:24]}"
            drop = {"drums": rnd.random() < 0.15, "vocals": rnd.random() < 0.10, "bass": rnd.random() < 0.10}
            mix = np.zeros((SECONDS * SR, 2), np.float32)
            mono = {}
            for s in STEMS:
                src = parts[s]
                start = rnd.randint(int(length[src] * 0.15), max(int(length[src] * 0.15), length[src] - SECONDS * SR - int(length[src] * 0.1)))
                x = window(d, src, s, start) * 10 ** (rnd.uniform(-6, 3) / 20)
                if drop.get(s):
                    x[:] = 0
                # Mono stems placed somewhere in the stereo field (equal-power pan), vocals near centre
                pan = rnd.uniform(-0.15, 0.15) if s == "vocals" else rnd.uniform(-0.6, 0.6)
                a = (pan + 1) * np.pi / 4
                mix += x[:, None] * np.array([np.cos(a), np.sin(a)], np.float32) * np.sqrt(2)
                mono[s] = x
            peak = np.abs(mix).max()
            g = 0.95 / peak if peak > 0.95 else 1.0
            for s in STEMS:  # stems scaled with the mix, so the labels match what is heard
                sf.write(os.path.join(d, f"{name}.{s}.flac"), np.clip(mono[s] * g, -1, 1), SR, subtype="PCM_16")
            sf.write(os.path.join(d, name + ".mix.wav"), mix * g, SR, subtype="PCM_16")
            made += 1
            manifest[name] = {s: (None if drop.get(s) else parts[s]) for s in STEMS}
            json.dump(manifest, open(mpath, "w"), indent=0)
            print(name, "dropped:", ",".join(k for k, v in drop.items() if v) or "-", flush=True)
    print(f"made {made} remixes")


if __name__ == "__main__":
    main()
