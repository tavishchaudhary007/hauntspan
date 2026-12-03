"""Spec lab-call-speed SP-2 (task 6): numbers for comparing a float16 voice with the float32 one (plain numpy, tested on the PC).

fp16 can fail in two audible ways: NaN or infinity (a layer overflowed) and clicks (a vocoder rounding step). `measure` gives both as
numbers; `spectral_distance` says how far two takes of the same line are in loudness per frequency band (they are different samples of a
random voice model, so a small distance, not zero, is what a healthy fp16 shows). The ears decide: the benchmark saves the WAVs.
"""
from __future__ import annotations

import numpy as np


def measure(x: np.ndarray, sr: int) -> dict:
    x = np.asarray(x, dtype=np.float64).reshape(-1)
    finite = np.isfinite(x)
    clean = np.where(finite, x, 0.0)
    rms = float(np.sqrt(np.mean(clean ** 2))) if clean.size else 0.0
    # A click is a sample-to-sample jump far larger than the signal's own movement: the second difference against the loudness.
    d2 = np.abs(clean[2:] - 2 * clean[1:-1] + clean[:-2]) if clean.size > 2 else np.zeros(1)
    return {
        "seconds": round(len(x) / sr, 3),
        "rms_db": round(20 * np.log10(rms + 1e-12), 2),
        "peak": round(float(np.max(np.abs(clean))) if clean.size else 0.0, 4),
        "nonfinite": int((~finite).sum()),
        "clipped_fraction": round(float(np.mean(np.abs(clean) >= 0.999)), 6) if clean.size else 0.0,
        "click_score": round(float(d2.max() / (rms + 1e-9)), 3),
    }


def _logmag(x: np.ndarray, n_fft: int = 1024, hop: int = 256) -> np.ndarray:
    x = np.nan_to_num(np.asarray(x, dtype=np.float64).reshape(-1))
    if len(x) < n_fft:
        x = np.pad(x, (0, n_fft - len(x)))
    win = np.hanning(n_fft)
    frames = np.stack([x[i:i + n_fft] * win for i in range(0, len(x) - n_fft + 1, hop)])
    return np.log10(np.abs(np.fft.rfft(frames, axis=1)) + 1e-6)


def spectral_distance(a: np.ndarray, b: np.ndarray) -> float:
    """Mean absolute difference of the average log spectrum (decades per frequency bin) of two signals: 0 for the same sound, and
    small for the same voice saying the same words. Independent of length and of exactly when each word falls."""
    la, lb = _logmag(a).mean(axis=0), _logmag(b).mean(axis=0)
    return round(float(np.mean(np.abs(la - lb))), 4)
