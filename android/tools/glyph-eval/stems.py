"""Four stems per song with Demucs (htdemucs_ft) on the GPU: vocals, drums, bass, other.

usage: stems.py <music dir> <out dir> [--model htdemucs_ft] [--limit N]
Walks <music dir> for audio files, skips songs already done, and writes per song:
  <name>.{vocals,drums,bass,other}.flac  the stems, MONO 16-bit (labels are worked out in mono;
                                          remix4.py pans them, so mono costs nothing and halves disk)
and appends to <out dir>/songs.json (name -> source file). The mix itself is not stored: mixwav.py
decodes it from the source file when truth4.py and GlyphEval need it. Names are short slugs without "+",
which marks remixes. A song found twice (same file name in two playlists) is done once.
"""
import json, os, re, subprocess, sys, time
import numpy as np
import soundfile as sf
import torch
from demucs.apply import apply_model
from demucs.pretrained import get_model

SR = 44100
AUDIO = (".m4a", ".mp3", ".opus", ".webm", ".flac", ".wav", ".ogg")


def slug(path):
    s = os.path.splitext(os.path.basename(path))[0].lower()
    s = re.sub(r"[^a-z0-9]+", "-", s).strip("-")
    return s[:60].strip("-") or "song"


def decode(path):
    raw = subprocess.run(["ffmpeg", "-v", "error", "-i", path, "-f", "f32le", "-ac", "2", "-ar", str(SR), "-"],
                         capture_output=True, check=True).stdout
    return np.frombuffer(raw, dtype="<f4").reshape(-1, 2).copy()


def main():
    src, out = sys.argv[1], sys.argv[2]
    args = sys.argv[3:]
    name_model = args[args.index("--model") + 1] if "--model" in args else "htdemucs_ft"
    limit = int(args[args.index("--limit") + 1]) if "--limit" in args else None
    os.makedirs(out, exist_ok=True)
    manifest_path = os.path.join(out, "songs.json")
    manifest = json.load(open(manifest_path, encoding="utf-8")) if os.path.exists(manifest_path) else {}
    done_src = {os.path.basename(v) for v in manifest.values()}
    files = sorted(os.path.join(r, f) for r, _, fs in os.walk(src) for f in fs if f.lower().endswith(AUDIO))
    todo, seen = [], set(done_src)
    for f in files:
        if os.path.basename(f) in seen:
            continue
        seen.add(os.path.basename(f))
        todo.append(f)
    if limit:
        todo = todo[:limit]
    print(f"{len(files)} files, {len(manifest)} done, {len(todo)} to separate with {name_model}", flush=True)
    model = get_model(name_model)
    model.eval()
    dev = "cuda"
    t0 = time.time()
    for k, f in enumerate(todo):
        base = slug(f)
        name, i = base, 2
        while name in manifest:
            name, i = f"{base}-{i}", i + 1
        try:
            x = decode(f)
        except subprocess.CalledProcessError as e:
            print(f"skip {f}: {e.stderr.decode(errors='replace')[:200]}", flush=True)
            continue
        if len(x) < SR * 20:
            print(f"skip {f}: under 20 s", flush=True)
            continue
        wav = torch.from_numpy(x.T).float()
        ref = wav.mean(0)
        mean, std = ref.mean(), ref.std() + 1e-8
        with torch.no_grad():
            st = apply_model(model, ((wav - mean) / std)[None], device=dev, shifts=1, split=True, overlap=0.25,
                             progress=False)[0]
        st = (st * std + mean).cpu().numpy()  # [sources, 2, T]
        for s, stem in zip(model.sources, st):
            sf.write(os.path.join(out, f"{name}.{s}.flac"), np.clip(stem.mean(axis=0), -1, 1), SR, subtype="PCM_16")
        manifest[name] = f
        json.dump(manifest, open(manifest_path, "w", encoding="utf-8"), ensure_ascii=False, indent=0)
        el = time.time() - t0
        print(f"[{k + 1}/{len(todo)}] {name} {len(x) / SR:.0f}s audio, {el / (k + 1):.1f} s/song avg, "
              f"eta {el / (k + 1) * (len(todo) - k - 1) / 60:.0f} min", flush=True)


if __name__ == "__main__":
    main()
