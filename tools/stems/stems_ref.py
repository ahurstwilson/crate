"""The stems pipeline that Crate runs on the phone, written in plain numpy.

Only the network itself runs in ONNX Runtime (file htdemucs.onnx, made by
export_htdemucs.py). Everything around it is here, step by step, and the
Kotlin code (feature/recorder/.../Stems*.kt) copies these steps:

  1. the whole track is levelled (minus its average, divided by its spread),
  2. cut into 7.8 s pieces (343980 samples at 44.1 kHz) that overlap by a quarter,
  3. each piece: spectrum (STFT, 4096 points, hop 1024) -> network -> back to
     sound (inverse STFT) + the network's own sound output,
  4. pieces are joined with triangle weights, then the levelling is undone.

Used by the model workflow to check the ONNX file against the real Demucs, and
to make a reference that the Kotlin code is tested against.
"""
import math

import numpy as np

SR = 44100
SEG = 343980          # int(7.8 * 44100): the length the network was trained on
NFFT = 4096
HOP = 1024
FRAMES = int(math.ceil(SEG / HOP))   # 336
BINS = NFFT // 2      # 2048 (the top bin is dropped)
SOURCES = ["drums", "bass", "other", "vocals"]


def hann(n):
    # torch.hann_window(n), periodic
    return 0.5 - 0.5 * np.cos(2 * np.pi * np.arange(n) / n)


def reflect_pad(x, left, right):
    return np.pad(x, ((0, 0), (left, right)), mode="reflect")


def stft(x):
    """x: [C, L] -> complex [C, NFFT/2+1, frames]; torch.stft(normalized, center, reflect)."""
    w = hann(NFFT)
    xp = reflect_pad(x, NFFT // 2, NFFT // 2)
    n = 1 + (xp.shape[-1] - NFFT) // HOP
    idx = np.arange(NFFT)[None, :] + HOP * np.arange(n)[:, None]
    frames = xp[:, idx] * w                       # [C, n, NFFT]
    z = np.fft.rfft(frames, axis=-1) / math.sqrt(NFFT)
    return np.transpose(z, (0, 2, 1))             # [C, F, n]


def istft(z, length):
    """z: complex [C, NFFT/2+1, n] -> [C, length]; torch.istft(normalized, center)."""
    w = hann(NFFT)
    c, _, n = z.shape
    frames = np.fft.irfft(np.transpose(z, (0, 2, 1)) * math.sqrt(NFFT), n=NFFT, axis=-1) * w
    total = NFFT + HOP * (n - 1)
    out = np.zeros((c, total))
    wsum = np.zeros(total)
    for i in range(n):
        out[:, i * HOP:i * HOP + NFFT] += frames[:, i]
        wsum[i * HOP:i * HOP + NFFT] += w * w
    start = NFFT // 2
    out = out[:, start:start + length]
    wsum = wsum[start:start + length]
    return out / np.where(wsum > 1e-11, wsum, 1.0)


def spec_in(piece):
    """piece [2, SEG] -> network input 'spec' [1, 4, 2048, 336] (HTDemucs._spec + _magnitude)."""
    le = FRAMES
    pad = HOP // 2 * 3
    x = reflect_pad(piece, pad, pad + le * HOP - piece.shape[-1])
    z = stft(x)[:, :-1, :]
    z = z[:, :, 2:2 + le]                         # [2, 2048, 336]
    m = np.stack([z.real, z.imag], axis=1)        # [2, 2(re/im), F, T]
    return m.reshape(1, 4, BINS, le).astype(np.float32), z


def spec_out_to_wave(spec_out):
    """network output 'spec_out' [1, 4, 4, 2048, 336] -> [4, 2, SEG] (HTDemucs._mask + _ispec)."""
    s = spec_out[0].astype(np.float64).reshape(4, 2, 2, BINS, FRAMES)
    z = s[:, :, 0] + 1j * s[:, :, 1]              # [4, 2, F, T]
    z = np.pad(z, ((0, 0), (0, 0), (0, 1), (0, 0)))
    z = np.pad(z, ((0, 0), (0, 0), (0, 0), (2, 2)))
    pad = HOP // 2 * 3
    le = HOP * int(math.ceil(SEG / HOP)) + 2 * pad
    out = np.zeros((4, 2, SEG))
    for k in range(4):
        x = istft(z[k], le)
        out[k] = x[:, pad:pad + SEG]
    return out


def run_piece(run, piece):
    """piece [2, SEG] -> stems [4, 2, SEG]. run(mix, spec) -> (spec_out, wave_out)."""
    spec, _ = spec_in(piece)
    spec_out, wave_out = run(piece[None].astype(np.float32), spec)
    return spec_out_to_wave(spec_out) + wave_out[0].astype(np.float64)


def triangle():
    half = SEG // 2
    w = np.concatenate([np.arange(1, half + 1), np.arange(SEG - half, 0, -1)]).astype(np.float64)
    return w / w.max()


def separate(run, mix, progress=None):
    """mix [2, L] at 44.1 kHz -> stems [4, 2, L] (demucs apply_model, shifts=0, overlap=0.25)."""
    ref = mix.mean(0)
    mean, std = ref.mean(), ref.std()
    x = (mix - mean) / (std + 1e-8)
    length = x.shape[-1]
    stride = int(0.75 * SEG)
    w = triangle()
    out = np.zeros((4, 2, length))
    total = np.zeros(length)
    offsets = list(range(0, length, stride))
    for i, off in enumerate(offsets):
        n = min(SEG, length - off)
        # A short last piece is centred, with the sound just before it in front (as demucs does).
        lead = (SEG - n) // 2
        start = off - lead
        piece = np.zeros((2, SEG))
        a, b = max(0, start), min(length, start + SEG)
        piece[:, a - start:b - start] = x[:, a:b]
        y = run_piece(run, piece)[:, :, lead:lead + n]
        out[:, :, off:off + n] += w[:n] * y
        total[off:off + n] += w[:n]
        if progress:
            progress(i + 1, len(offsets))
    out /= total
    return out * std + mean


def ort_runner(path, threads=0):
    import onnxruntime as ort
    so = ort.SessionOptions()
    if threads:
        so.intra_op_num_threads = threads
    sess = ort.InferenceSession(path, so, providers=["CPUExecutionProvider"])

    def run(mix, spec):
        a, b = sess.run(["spec_out", "wave_out"], {"mix": mix, "spec": spec})
        return a, b
    return run


def test_signal(seconds=20, sr=SR, seed=1):
    """A small made-up song: kick and hats, a bassline, chords and a 'voice' that glides."""
    rng = np.random.default_rng(seed)
    t = np.arange(int(seconds * sr)) / sr
    beat = 60 / 120
    drums = np.zeros_like(t)
    for k in range(int(seconds / beat)):
        s = int(k * beat * sr)
        n = min(int(0.25 * sr), len(t) - s)
        tt = np.arange(n) / sr
        drums[s:s + n] += np.sin(2 * np.pi * (50 + 120 * np.exp(-tt * 30)) * tt) * np.exp(-tt * 12)
        h = s + int(beat / 2 * sr)
        if h + 2000 < len(t):
            drums[h:h + 2000] += 0.3 * rng.standard_normal(2000) * np.exp(-np.arange(2000) / 300)
    notes = [55, 55, 65.4, 49]
    bass = np.zeros_like(t)
    for k in range(int(seconds / (2 * beat))):
        s = int(k * 2 * beat * sr)
        n = min(int(2 * beat * sr), len(t) - s)
        tt = np.arange(n) / sr
        f = notes[k % 4]
        bass[s:s + n] = 0.5 * np.tanh(2 * np.sin(2 * np.pi * f * tt)) * np.minimum(1, tt * 50)
    chords = sum(0.08 * np.sign(np.sin(2 * np.pi * f * t)) for f in (261.6, 329.6, 392.0))
    vib = 330 + 40 * np.sin(2 * np.pi * 0.25 * t) + 5 * np.sin(2 * np.pi * 5 * t)
    voice = 0.25 * np.sin(2 * np.pi * np.cumsum(vib) / sr) * (0.5 + 0.5 * np.sin(2 * np.pi * 0.5 * t) ** 2)
    left = drums + bass + chords + 0.8 * voice
    right = drums + bass + 0.7 * chords + voice
    mix = np.stack([left, right]) * 0.3
    return mix.astype(np.float32)
