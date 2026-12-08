"""Checks the Whisper word timings against the song's published synced lyrics (LrcLib).

usage: check_lyrics.py <dir> [name ...]
Per song: how many of the lyric words Whisper also heard (word-level match in order, so the
transcript is about the right song and the right words), and how far each lyric line's stamp sits
from the start of the first matched Whisper word in it (median and spread): the timing check.
"""
import difflib, json, os, re, sys
import numpy as np


def toks(text):
    return [t for t in re.findall(r"[\w']+", text.lower())]


def lrc(path):
    lines = []
    for raw in open(path, encoding="utf-8"):
        stamps = re.findall(r"\[(\d+):(\d+(?:\.\d+)?)\]", raw)
        text = re.sub(r"\[[^\]]*\]", "", raw).strip()
        for m, s in stamps:
            if text:
                lines.append((int(m) * 60 + float(s), text))
    return sorted(lines)


d = sys.argv[1]
names = sys.argv[2:] or sorted(f[:-4] for f in os.listdir(d) if f.endswith(".lrc") and "+" not in f)
print("song | lyric words | heard by Whisper % | line stamp minus first word: median ms, IQR ms | lines timed")
for name in names:
    lines = lrc(os.path.join(d, name + ".lrc"))
    words = json.load(open(os.path.join(d, name + ".words.json"), encoding="utf-8"))["words"]
    lt, lw = [], []
    for li, (t, text) in enumerate(lines):
        for w in toks(text):
            lt.append(li); lw.append(w)
    wt = [toks(w["word"])[0] if toks(w["word"]) else "" for w in words]
    sm = difflib.SequenceMatcher(a=lw, b=wt, autojunk=False)
    first = {}
    matched = 0
    for a, b, n in sm.get_matching_blocks():
        for k in range(n):
            matched += 1
            li = lt[a + k]
            first.setdefault(li, words[b + k]["start"])
            # only the line's first word counts for timing
    offsets = []
    for li, (t, text) in enumerate(lines):
        if li in first:
            # the matched word must be the line's first word for a fair timing check
            idx = lt.index(li)
            for a, b, n in sm.get_matching_blocks():
                if a <= idx < a + n:
                    offsets.append((t - words[b + idx - a]["start"]) * 1000)
                    break
    o = np.array(offsets)
    q = np.percentile(o, [25, 50, 75]) if len(o) else [0, 0, 0]
    print(f"{name} | {len(lw)} | {100 * matched / max(1, len(lw)):.0f} | {q[1]:+.0f}, {q[2] - q[0]:.0f} | {len(o)}/{len(lines)}")
