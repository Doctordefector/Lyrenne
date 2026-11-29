"""UVR's MDX-Net Inst HQ 3 run directly with onnxruntime (UVR's own separation, no GUI).

usage: separate.py <song> <outdir>
Writes <outdir>/<name>.mix.wav (44.1 kHz stereo 16-bit, what the Glyph analyzer hears) and
<outdir>/<name>.vocals.wav (mix minus UVR's instrumental), the ground truth for "someone sings".
"""
import os, subprocess, sys, wave
import numpy as np
import onnxruntime as ort

MODEL = r"S:\Apps\Ultimate Vocal Remover\models\MDX_Net_Models\UVR-MDX-NET-Inst_HQ_3.onnx"
# From UVR's model_data.json for this model
N_FFT, HOP, DIM_F, DIM_T, COMPENSATE = 6144, 1024, 3072, 256, 1.022
CHUNK = HOP * (DIM_T - 1)
TRIM = N_FFT // 2
GEN = CHUNK - 2 * TRIM
WINDOW = (0.5 - 0.5 * np.cos(2 * np.pi * np.arange(N_FFT) / N_FFT)).astype(np.float32)  # periodic Hann, as torch


def decode(path):
    raw = subprocess.run(["ffmpeg", "-v", "error", "-i", path, "-f", "f32le", "-ac", "2", "-ar", "44100", "-"],
                         capture_output=True, check=True).stdout
    return np.frombuffer(raw, dtype=np.float32).reshape(-1, 2).T.copy()


def stft(x):  # [2, CHUNK] -> [4, DIM_F, DIM_T], channel order ch0 re, ch0 im, ch1 re, ch1 im
    xp = np.pad(x, ((0, 0), (N_FFT // 2, N_FFT // 2)), mode="reflect")
    idx = np.arange(DIM_T)[:, None] * HOP + np.arange(N_FFT)[None, :]
    frames = xp[:, idx] * WINDOW  # [2, T, N]
    spec = np.fft.rfft(frames, axis=-1).transpose(0, 2, 1)  # [2, F, T]
    out = np.stack([spec.real, spec.imag], axis=1).reshape(4, -1, DIM_T)
    return out[:, :DIM_F].astype(np.float32)


def istft(y):  # [4, DIM_F, DIM_T] -> [2, CHUNK]
    full = np.zeros((4, N_FFT // 2 + 1, DIM_T), dtype=np.float32)
    full[:, :DIM_F] = y
    c = full.reshape(2, 2, -1, DIM_T)
    spec = (c[:, 0] + 1j * c[:, 1]).transpose(0, 2, 1)  # [2, T, F]
    frames = np.fft.irfft(spec, n=N_FFT, axis=-1) * WINDOW
    length = N_FFT + HOP * (DIM_T - 1)
    out = np.zeros((2, length), dtype=np.float64)
    norm = np.zeros(length, dtype=np.float64)
    for t in range(DIM_T):
        out[:, t * HOP:t * HOP + N_FFT] += frames[:, t]
        norm[t * HOP:t * HOP + N_FFT] += WINDOW ** 2
    out /= np.maximum(norm, 1e-8)
    return out[:, N_FFT // 2:N_FFT // 2 + CHUNK].astype(np.float32)


def instrumental(mix, session):
    n = mix.shape[1]
    pad = GEN - n % GEN
    padded = np.concatenate([np.zeros((2, TRIM), np.float32), mix, np.zeros((2, pad + TRIM), np.float32)], axis=1)
    parts = []
    for i in range(0, n + pad, GEN):
        spec = stft(padded[:, i:i + CHUNK])
        res = session.run(None, {"input": spec[None]})[0][0]
        parts.append(istft(res)[:, TRIM:-TRIM])
    return np.concatenate(parts, axis=1)[:, :n] * COMPENSATE


def write(path, x):
    pcm = (np.clip(x.T, -1, 1) * 32767).astype("<i2")
    with wave.open(path, "wb") as w:
        w.setnchannels(2); w.setsampwidth(2); w.setframerate(44100); w.writeframes(pcm.tobytes())


if __name__ == "__main__":
    song, outdir = sys.argv[1], sys.argv[2]
    name = sys.argv[3] if len(sys.argv) > 3 else os.path.splitext(os.path.basename(song))[0]
    os.makedirs(outdir, exist_ok=True)
    mix = decode(song)
    session = ort.InferenceSession(MODEL, providers=["CPUExecutionProvider"])
    inst = instrumental(mix, session)
    write(os.path.join(outdir, name + ".mix.wav"), mix)
    write(os.path.join(outdir, name + ".vocals.wav"), mix - inst)
    print(f"{name}: {mix.shape[1] / 44100:.1f} s separated")
