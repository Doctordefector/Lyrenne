"""Decodes songs back to <name>.mix.wav (44.1 kHz stereo 16-bit) for GlyphEval, from songs.json.

usage: mixwav.py <dir> [name ...]     (stems.py keeps no mix: a WAV is 10x the m4a, so it is
temporary; the pipeline deletes it once the song's features and truth exist)
"""
import json, os, subprocess, sys

d = sys.argv[1]
songs = json.load(open(os.path.join(d, "songs.json"), encoding="utf-8"))
for name in sys.argv[2:] or sorted(songs):
    out = os.path.join(d, name + ".mix.wav")
    if not os.path.exists(out):
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", songs[name], "-ac", "2", "-ar", "44100",
                        "-c:a", "pcm_s16le", out], check=True)
