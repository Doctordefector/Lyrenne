"""Whisper word timestamps on a UVR vocal stem: when each word is said.

usage: transcribe.py <vocals.wav> <out.json>
"""
import json, subprocess, sys
import numpy as np
from faster_whisper import WhisperModel

vocals, out = sys.argv[1], sys.argv[2]
# Decoded here (16 kHz mono float), so faster-whisper never touches PyAV
audio = np.frombuffer(subprocess.run(["ffmpeg", "-v", "error", "-i", vocals, "-f", "f32le", "-ac", "1", "-ar", "16000", "-"],
                                     capture_output=True, check=True).stdout, dtype=np.float32)
try:
    model = WhisperModel("medium", device="cuda", compute_type="float16")
    segments, info = model.transcribe(audio, word_timestamps=True, vad_filter=False, beam_size=5)
    segments = list(segments)
except Exception as e:  # no CUDA libraries: CPU is slower but fine for a few songs
    print("CUDA failed, using CPU:", str(e)[:120])
    model = WhisperModel("small", device="cpu", compute_type="int8")
    segments, info = model.transcribe(audio, word_timestamps=True, vad_filter=False, beam_size=5)
    segments = list(segments)
words = [{"start": w.start, "end": w.end, "word": w.word, "p": w.probability}
         for s in segments for w in (s.words or [])]
json.dump({"language": info.language, "words": words}, open(out, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
print(f"{vocals}: {len(words)} words, language {info.language}")
