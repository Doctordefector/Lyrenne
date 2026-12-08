"""Whisper word timestamps on a UVR vocal stem: when each word is said.

usage: transcribe.py <vocals.wav> <out.json> [lang] [lyrics.lrc]

Whisper invents words over instrumentals ("Thank you for watching") and drifts on sung lines, so
the words it gives are not trusted as they come:
- With the song's synced lyrics, their text is the prompt, so Whisper hears the real words.
- A word is kept only where the vocal stem really carries singing at that moment, and only inside
  a lyric line's span when the lyrics are there (a word in a gap the lyrics leave is invented).
- Words Whisper is nearly sure it did not hear (p < 0.15) are dropped; with no lyrics to check
  against, anything under p 0.5.
- Its loops are dropped: the same word four or more times running ("man, man, man, man").
Everything dropped is counted in the output, so a song that is mostly invented shows up.
"""
import glob, json, os, re, site, subprocess, sys, wave
import numpy as np

# The venv's nvidia wheels carry cuBLAS/cuDNN, so no system CUDA install is needed
for d in glob.glob(os.path.join(site.getsitepackages()[-1], "nvidia", "*", "bin")):
    os.add_dll_directory(d)
    os.environ["PATH"] = d + os.pathsep + os.environ["PATH"]
from faster_whisper import WhisperModel

vocals, out = sys.argv[1], sys.argv[2]
lang = sys.argv[3] if len(sys.argv) > 3 and sys.argv[3] not in ("", "-") else None
lrc_path = sys.argv[4] if len(sys.argv) > 4 else None

lines = []  # (start s, text)
if lrc_path and os.path.exists(lrc_path):
    for raw in open(lrc_path, encoding="utf-8"):
        for m in re.finditer(r"\[(\d+):(\d+(?:\.\d+)?)\]", raw):
            text = re.sub(r"\[[^\]]*\]", "", raw).strip()
            lines.append((int(m.group(1)) * 60 + float(m.group(2)), text))
    lines.sort()
prompt = " ".join(dict.fromkeys(t for _, t in lines if t))[:600] or None

audio = np.frombuffer(subprocess.run(["ffmpeg", "-v", "error", "-i", vocals, "-f", "f32le", "-ac", "1", "-ar", "16000", "-"],
                                     capture_output=True, check=True).stdout, dtype=np.float32)
model = WhisperModel("large-v3", device="cuda", compute_type="float16")
segments, info = model.transcribe(audio, word_timestamps=True, vad_filter=False, beam_size=5, language=lang,
                                  initial_prompt=prompt, condition_on_previous_text=False)
segments = list(segments)

# Vocal stem loudness every 10 ms, for "is anyone singing here"
with wave.open(vocals) as w:
    x = np.frombuffer(w.readframes(w.getnframes()), dtype="<i2").reshape(-1, 2).astype(np.float32).mean(axis=1) / 32768
hop = 441
db = 10 * np.log10(np.array([np.mean(x[i:i + hop * 3] ** 2) for i in range(0, len(x) - hop * 3, hop)]) + 1e-12)
singing = (db > np.percentile(db, 95) - 28) & (db > -48)


def sung(a, b):
    i, j = int(a * 100), max(int(b * 100), int(a * 100) + 1)
    return singing[i:j].mean() >= 0.3 if i < len(singing) else False


def in_line(t):
    if not lines:
        return True
    for k, (s, text) in enumerate(lines):
        e = lines[k + 1][0] if k + 1 < len(lines) else s + 10
        if text and s - 1.0 <= t <= min(e, s + 12) + 0.3:
            return True
    return False


kept, dropped = [], {"silent": 0, "outside lyrics": 0, "unsure": 0, "loop": 0}
allw = [w for s in segments for w in (s.words or [])]
norm = [re.sub(r"\W", "", w.word.lower()) for w in allw]
loop = set()
i = 0
while i < len(allw):
    j = i
    while j + 1 < len(allw) and norm[j + 1] == norm[i] and norm[i]:
        j += 1
    if j - i + 1 >= 4:
        loop.update(range(i, j + 1))
    i = j + 1
for idx, w in enumerate(allw):
    if idx in loop:
        dropped["loop"] += 1
    elif w.probability < (0.15 if lines else 0.5):
        dropped["unsure"] += 1
    elif not sung(w.start, w.end):
        dropped["silent"] += 1
    elif not in_line(w.start):
        dropped["outside lyrics"] += 1
    else:
        kept.append({"start": w.start, "end": w.end, "word": w.word.strip(), "p": round(w.probability, 2)})
json.dump({"language": info.language, "words": kept, "dropped": dropped, "lyrics": bool(lines)},
          open(out, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
print(f"{os.path.basename(vocals)}: {len(kept)} words kept, dropped {dropped}, language {info.language}")
