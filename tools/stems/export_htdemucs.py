"""Turn Meta's Demucs v4 'htdemucs' (4 stems) into one ONNX file for the phone.

Run by .github/workflows/stems-model.yml (GitHub's builders can reach Meta's
file host). The ONNX graph is the network only: the spectrum in and out (STFT)
is done by the app, as in stems_ref.py, because ONNX has no inverse STFT.

  inputs : mix      float32 [1, 2, 343980]          the levelled 7.8 s stereo piece
           spec     float32 [1, 4, 2048, 336]       its spectrum (left re, left im, right re, right im)
  outputs: spec_out float32 [1, 4, 4, 2048, 336]    each stem's spectrum, same layout
           wave_out float32 [1, 4, 2, 343980]       each stem's sound from the time branch

Stems in order: drums, bass, other, vocals.
"""
import argparse
import hashlib
import json
import os
import sys
import time

import numpy as np
import torch

sys.path.insert(0, os.path.dirname(__file__))
import stems_ref as ref  # noqa: E402


class Core(torch.nn.Module):
    """HTDemucs.forward from after the spectrum to before the inverse spectrum."""

    def __init__(self, m):
        super().__init__()
        self.m = m

    def forward(self, mix, mag):
        m = self.m
        x = mag
        B, C, Fq, T = x.shape
        mean = x.mean(dim=(1, 2, 3), keepdim=True)
        std = x.std(dim=(1, 2, 3), keepdim=True)
        x = (x - mean) / (1e-5 + std)
        xt = mix
        meant = xt.mean(dim=(1, 2), keepdim=True)
        stdt = xt.std(dim=(1, 2), keepdim=True)
        xt = (xt - meant) / (1e-5 + stdt)
        saved, saved_t, lengths, lengths_t = [], [], [], []
        for idx, encode in enumerate(m.encoder):
            lengths.append(x.shape[-1])
            inject = None
            if idx < len(m.tencoder):
                lengths_t.append(xt.shape[-1])
                tenc = m.tencoder[idx]
                xt = tenc(xt)
                if not tenc.empty:
                    saved_t.append(xt)
                else:
                    inject = xt
            x = encode(x, inject)
            if idx == 0 and m.freq_emb is not None:
                frs = torch.arange(x.shape[-2], device=x.device)
                emb = m.freq_emb(frs).t()[None, :, :, None].expand_as(x)
                x = x + m.freq_emb_scale * emb
            saved.append(x)
        if m.crosstransformer:
            if m.bottom_channels:
                b, c, f, t = x.shape
                x = x.reshape(b, c, f * t)
                x = m.channel_upsampler(x)
                x = x.reshape(b, -1, f, t)
                xt = m.channel_upsampler_t(xt)
            x, xt = m.crosstransformer(x, xt)
            if m.bottom_channels:
                b, c, f, t = x.shape
                x = x.reshape(b, c, f * t)
                x = m.channel_downsampler(x)
                x = x.reshape(b, -1, f, t)
                xt = m.channel_downsampler_t(xt)
        for idx, decode in enumerate(m.decoder):
            skip = saved.pop(-1)
            x, pre = decode(x, skip, lengths.pop(-1))
            offset = m.depth - len(m.tdecoder)
            if idx >= offset:
                tdec = m.tdecoder[idx - offset]
                length_t = lengths_t.pop(-1)
                if tdec.empty:
                    pre = pre[:, :, 0]
                    xt, _ = tdec(pre, None, length_t)
                else:
                    skip = saved_t.pop(-1)
                    xt, _ = tdec(xt, skip, length_t)
        S = len(m.sources)
        x = x.view(B, S, -1, Fq, T)
        x = x * std[:, None] + mean[:, None]
        xt = xt.view(B, S, -1, mix.shape[-1])
        xt = xt * stdt[:, None] + meant[:, None]
        return x, xt


def snr(a, b):
    return 10 * np.log10(np.sum(b ** 2) / max(np.sum((a - b) ** 2), 1e-20))


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--out", default="out")
    a = p.parse_args()
    os.makedirs(a.out, exist_ok=True)
    from demucs.pretrained import get_model
    from demucs.apply import apply_model

    bag = get_model("htdemucs")
    assert len(bag.models) == 1, "htdemucs should be a single model"
    model = bag.models[0].eval()
    print("sources", model.sources, "samplerate", model.samplerate, "segment", float(model.segment))
    assert list(model.sources) == ref.SOURCES and model.samplerate == ref.SR
    assert int(model.segment * model.samplerate) == ref.SEG
    core = Core(model).eval()
    # The fused attention fast path has no ONNX form; the plain path gives the same answer.
    torch.backends.mha.set_fastpath_enabled(False)

    rng = np.random.default_rng(0)
    piece = (rng.standard_normal((2, ref.SEG)) * 0.1).astype(np.float32)
    spec, _ = ref.spec_in(piece)
    mix_t, spec_t = torch.from_numpy(piece[None]), torch.from_numpy(spec)
    path = os.path.join(a.out, "htdemucs.onnx")
    with torch.no_grad():
        torch.onnx.export(core, (mix_t, spec_t), path, input_names=["mix", "spec"],
                          output_names=["spec_out", "wave_out"], opset_version=17,
                          do_constant_folding=True, dynamo=False)
    size = os.path.getsize(path)
    print("onnx size MB", size / 1e6)

    # 1. One piece: torch model vs ONNX file plus the numpy steps.
    with torch.no_grad():
        want = model(mix_t)[0].numpy()
    run = ref.ort_runner(path)
    got = ref.run_piece(run, piece)
    s1 = snr(got, want)
    print("one piece, ONNX + numpy vs torch: SNR dB", s1)

    # 2. A whole made-up song: apply_model (shifts=0) vs ref.separate.
    mix = ref.test_signal(20)
    with torch.no_grad():
        x = torch.from_numpy(mix)
        r = x.mean(0)
        xn = (x - r.mean()) / r.std()
        want = apply_model(model, xn[None], shifts=0, split=True, overlap=0.25)[0]
        want = (want * r.std() + r.mean()).numpy()
    t0 = time.time()
    got = ref.separate(run, mix.astype(np.float64))
    took = time.time() - t0
    s2 = [snr(got[k], want[k]) for k in range(4)]
    print("whole song, per stem SNR dB", dict(zip(ref.SOURCES, s2)), "took", took)
    assert s1 > 40, s1
    assert min(s2) > 25, s2

    # Speed on this builder, per 7.8 s piece, with 4 threads (a rough guide only).
    run4 = ref.ort_runner(path, threads=4)
    run4(piece[None], spec)
    t0 = time.time()
    for _ in range(3):
        run4(piece[None], spec)
    per = (time.time() - t0) / 3
    print("network per piece, 4 threads, s:", per)

    np.save(os.path.join(a.out, "test_mix.npy"), mix)
    np.save(os.path.join(a.out, "test_stems.npy"), got.astype(np.float32))
    sha = hashlib.sha256(open(path, "rb").read()).hexdigest()
    info = {"name": "htdemucs", "file": "htdemucs.onnx", "bytes": size, "sha256": sha,
            "sources": ref.SOURCES, "sampleRate": ref.SR, "segment": ref.SEG,
            "check": {"onePieceSnrDb": round(float(s1), 1),
                      "songSnrDb": [round(float(v), 1) for v in s2],
                      "builderSecondsPerPiece": round(per, 2)}}
    json.dump(info, open(os.path.join(a.out, "model.json"), "w"), indent=1)
    print(json.dumps(info, indent=1))


if __name__ == "__main__":
    main()
