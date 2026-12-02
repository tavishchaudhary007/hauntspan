"""Aged voice for the lab (spec real-call-realism RR-1).

Runs after Chatterbox and before MuseTalk, so the lips sync to the aged audio. Everything here is CPU only
(praat-parselmouth, numpy, scipy, pyloudnorm). Strength s = clamp((looksAge - realAge) / 50, 0, 1); at s = 0 the
voice is only resampled and loudness-normalised.

Order: pauses -> pitch + tremor (Praat Manipulation) -> formants (Change gender) -> tempo (Lengthen) -> breath
-> high shelf -> -16 LUFS -> 24 kHz mono WAV.
"""
from __future__ import annotations

import math
from dataclasses import asdict, dataclass
from pathlib import Path

import numpy as np

SR = 24_000
LUFS = -16.0
BREATH_DB = -32.0
SHELF_DB = -2.0
SHELF_HZ = 8000.0
F0_MIN, F0_MAX = 75.0, 600.0
MIN_PAUSE_S = 0.08
MAX_PAUSE_ADD_S = 0.25
PAUSE_STRETCH = 0.40
DEFAULT_MEDIAN_HZ = 150.0


def strength(looks: float, real: float) -> float:
    """RR-1.2: 0 when the future looks no older than the person, 1 at 50 years older or more."""
    return min(1.0, max(0.0, (looks - real) / 50.0))


@dataclass
class AgeVoiceSettings:
    strength: float
    median_hz: float
    semitones: float          # how far the pitch median is lowered
    formant_ratio: float      # Praat "Change gender" formant shift ratio
    tempo: float              # 1.0 = unchanged, 0.90 = 10% slower
    pause_stretch: float      # pauses grow by up to this share (each at most +250 ms)
    tremor_hz: float
    tremor_depth: float       # share of the pitch, on vowels only
    breath_db: float
    shelf_db: float
    shelf_hz: float
    lufs: float
    pause_added_s: float = 0.0    # filled in by age_voice: seconds added by the pause stretch


def settings(looks: float, real: float, median_hz: float, seed: int = 0) -> AgeVoiceSettings:
    s = strength(looks, real)
    rng = np.random.default_rng(seed)
    u = min(1.0, max(0.0, (median_hz - 100.0) / 100.0))      # 1 semitone at 100 Hz or lower, 2.5 at 200 Hz or higher
    return AgeVoiceSettings(
        strength=s, median_hz=float(median_hz), semitones=(1.0 + 1.5 * u) * s, formant_ratio=1.0 - 0.05 * s,
        tempo=1.0 - 0.10 * s, pause_stretch=PAUSE_STRETCH * s, tremor_hz=float(rng.uniform(4.0, 6.0)),
        tremor_depth=float(rng.uniform(0.005, 0.015)) * s, breath_db=BREATH_DB, shelf_db=SHELF_DB,
        shelf_hz=SHELF_HZ, lufs=LUFS,
    )


def expected_duration(src_seconds: float, st: AgeVoiceSettings) -> float:
    """Length of the aged audio: the source plus the lengthened pauses, then slowed by the tempo."""
    return (src_seconds + st.pause_added_s) / st.tempo


# ---------------------------------------------------------------- wav io

def read_wav(path: Path, sr: int = SR) -> tuple[np.ndarray, int]:
    """Mono float64 in -1..1 at [sr] (resampled when the file differs)."""
    from scipy.io import wavfile
    from scipy.signal import resample_poly

    rate, x = wavfile.read(str(path))
    if x.dtype == np.uint8:
        x = (x.astype(np.float64) - 128.0) / 128.0
    elif np.issubdtype(x.dtype, np.integer):
        x = x.astype(np.float64) / float(np.iinfo(x.dtype).max + 1)
    else:
        x = x.astype(np.float64)
    if x.ndim > 1:
        x = x.mean(axis=1)
    if rate != sr:
        g = math.gcd(int(rate), sr)
        x = resample_poly(x, sr // g, int(rate) // g)
    return x, sr


def write_wav(path: Path, x: np.ndarray, sr: int = SR) -> Path:
    from scipy.io import wavfile

    wavfile.write(str(path), sr, (np.clip(x, -1.0, 1.0) * 32767.0).astype(np.int16))
    return path


# ---------------------------------------------------------------- analysis helpers

def rms_envelope(x: np.ndarray, sr: int, step_s: float = 0.01) -> np.ndarray:
    """RMS per [step_s] frame."""
    h = max(1, int(round(sr * step_s)))
    n = len(x) // h
    if n == 0:
        return np.zeros(0)
    return np.sqrt(np.mean(x[: n * h].reshape(n, h) ** 2, axis=1))


def find_pauses(x: np.ndarray, sr: int) -> list[tuple[int, int]]:
    """(start, end) samples of silences of 80 ms or more inside the speech (not the lead-in or the tail)."""
    env = rms_envelope(x, sr)
    if len(env) == 0 or env.max() <= 0:
        return []
    thr = 10 ** (-35 / 20) * np.percentile(env, 95)
    quiet = env < thr
    h = int(round(sr * 0.01))
    need = int(round(MIN_PAUSE_S / 0.01))
    out, i = [], 0
    while i < len(quiet):
        if not quiet[i]:
            i += 1
            continue
        j = i
        while j < len(quiet) and quiet[j]:
            j += 1
        if j - i >= need and i > 0 and j < len(quiet):
            out.append((i * h, j * h))
        i = j
    return out


def stretch_pauses(x: np.ndarray, sr: int, s: float) -> tuple[np.ndarray, float]:
    """Lengthens each pause by up to 40% x s (at most +250 ms) by repeating its own near-silence."""
    parts, last, added = [], 0, 0
    for a, b in find_pauses(x, sr):
        extra = int(min(PAUSE_STRETCH * s * (b - a), MAX_PAUSE_ADD_S * sr))
        parts.append(x[last:a])
        seg = x[a:b]
        parts.append(np.resize(seg, len(seg) + extra) if extra > 0 else seg)
        last, added = b, added + extra
    if not parts:
        return x, 0.0
    parts.append(x[last:])
    return np.concatenate(parts), added / sr


def vowel_weight(x: np.ndarray, sr: int, times: np.ndarray) -> np.ndarray:
    """0..1 per time: 1 on the loudest voiced frames (vowels), 0 below about half of the loud level."""
    env = rms_envelope(x, sr)
    if len(env) == 0 or env.max() <= 0:
        return np.zeros(len(times))
    ref = np.percentile(env[env > 0.05 * env.max()], 90) if (env > 0.05 * env.max()).any() else env.max()
    idx = np.clip((np.asarray(times) / 0.01).astype(int), 0, len(env) - 1)
    return np.clip((env[idx] / ref - 0.5) / 0.5, 0.0, 1.0)


def shape_pitch(times: np.ndarray, freqs: np.ndarray, semitones: float, tremor_hz: float, depth: float,
                weight: np.ndarray) -> np.ndarray:
    """New pitch-tier values: lowered by [semitones], with a tremor of [depth] weighted to vowels."""
    wobble = 1.0 + depth * np.sin(2 * np.pi * tremor_hz * np.asarray(times)) * weight
    return np.asarray(freqs) * 2.0 ** (-semitones / 12.0) * wobble


def add_breath(x: np.ndarray, sr: int, db: float, seed: int) -> np.ndarray:
    """Band-passed noise (1 to 6 kHz) [db] under the voice, gated to the voiced parts."""
    from scipy.signal import butter, sosfilt

    env = rms_envelope(x, sr)
    if len(env) == 0 or env.max() <= 0:
        return x
    gate = (env > 0.1 * env.max()).astype(np.float64)
    gate = np.convolve(gate, np.ones(5) / 5, mode="same")                 # about 50 ms of smoothing
    g = np.interp(np.arange(len(x)) / sr, (np.arange(len(env)) + 0.5) * 0.01, gate)
    voiced = g > 0.5
    voice_rms = float(np.sqrt(np.mean(x[voiced] ** 2))) if voiced.any() else float(np.sqrt(np.mean(x ** 2)))
    noise = np.random.default_rng(seed).standard_normal(len(x))
    noise = sosfilt(butter(2, [1000.0, 6000.0], btype="band", fs=sr, output="sos"), noise)
    noise *= voice_rms * 10 ** (db / 20) / (float(np.sqrt(np.mean(noise ** 2))) + 1e-12)
    return x + noise * g


def high_shelf(x: np.ndarray, sr: int, db: float, f0: float) -> np.ndarray:
    """RBJ cookbook high-shelf biquad (slope 1)."""
    from scipy.signal import lfilter

    A = 10 ** (db / 40)
    w = 2 * np.pi * f0 / sr
    cw, sw = math.cos(w), math.sin(w)
    alpha = sw / 2 * math.sqrt(2)
    r = 2 * math.sqrt(A) * alpha
    b = [A * ((A + 1) + (A - 1) * cw + r), -2 * A * ((A - 1) + (A + 1) * cw), A * ((A + 1) + (A - 1) * cw - r)]
    a = [(A + 1) - (A - 1) * cw + r, 2 * ((A - 1) - (A + 1) * cw), (A + 1) - (A - 1) * cw - r]
    return lfilter(np.array(b) / a[0], np.array(a) / a[0], x)


def normalise_loudness(x: np.ndarray, sr: int, lufs: float = LUFS) -> np.ndarray:
    import pyloudnorm as pyln

    try:
        loud = pyln.Meter(sr).integrated_loudness(x)
    except ValueError:      # shortcut: under 0.4 s (an "Ah."), BS.1770 cannot gate; match RMS to lufs - 4 dB instead
        loud = -math.inf
    if math.isfinite(loud):
        y = x * 10 ** ((lufs - loud) / 20)
    else:
        rms = float(np.sqrt(np.mean(x ** 2)))
        y = x * (10 ** ((lufs - 4) / 20) / rms) if rms > 1e-9 else x
    peak = float(np.max(np.abs(y))) if len(y) else 0.0
    return y * (0.99 / peak) if peak > 0.99 else y


# ---------------------------------------------------------------- praat

def _median_pitch(snd) -> float:
    f = snd.to_pitch(pitch_floor=F0_MIN, pitch_ceiling=F0_MAX).selected_array["frequency"]
    f = f[f > 0]
    return float(np.median(f)) if len(f) else DEFAULT_MEDIAN_HZ


def _praat_pitch(x: np.ndarray, snd, st: AgeVoiceSettings):
    """Pitch lowered and tremor added through a Manipulation object; returns the resynthesised Sound."""
    from parselmouth.praat import call

    manip = call(snd, "To Manipulation", 0.01, F0_MIN, F0_MAX)
    tier = call(manip, "Extract pitch tier")
    n = int(call(tier, "Get number of points"))
    if n == 0:
        return snd
    times = np.array([call(tier, "Get time from index", i + 1) for i in range(n)])
    freqs = np.array([call(tier, "Get value at index", i + 1) for i in range(n)])
    new = shape_pitch(times, freqs, st.semitones, st.tremor_hz, st.tremor_depth, vowel_weight(x, SR, times))
    nt = call("Create PitchTier", "aged", snd.xmin, snd.xmax)
    for t, f in zip(times, new):
        call(nt, "Add point", float(t), float(f))
    call([nt, manip], "Replace pitch tier")
    return call(manip, "Get resynthesis (overlap-add)")


def age_voice(src: Path, out: Path, looks: float, real: float, seed: int = 0) -> AgeVoiceSettings:
    """Ages the WAV [src] into [out] (24 kHz mono WAV, -16 LUFS). Returns the settings used."""
    x, sr = read_wav(src)
    s = strength(looks, real)
    if s <= 0 or len(x) < sr // 10:
        st = settings(looks, real, DEFAULT_MEDIAN_HZ, seed)
        write_wav(out, normalise_loudness(x, sr), sr)
        return st
    import parselmouth
    from parselmouth.praat import call

    st = settings(looks, real, _median_pitch(parselmouth.Sound(x, sampling_frequency=sr)), seed)
    x, st.pause_added_s = stretch_pauses(x, sr, s)
    snd = parselmouth.Sound(x, sampling_frequency=sr)
    snd = _praat_pitch(x, snd, st)
    if st.formant_ratio != 1.0:
        snd = call(snd, "Change gender", F0_MIN, F0_MAX, st.formant_ratio, 0, 1.0, 1.0)
    if st.tempo != 1.0:
        snd = call(snd, "Lengthen (overlap-add)", F0_MIN, F0_MAX, 1.0 / st.tempo)
    y = np.asarray(snd.values[0], dtype=np.float64)
    y = add_breath(y, sr, st.breath_db, seed)
    y = high_shelf(y, sr, st.shelf_db, st.shelf_hz)
    write_wav(out, normalise_loudness(y, sr), sr)
    return st


def as_dict(st: AgeVoiceSettings) -> dict:
    return {k: (round(v, 4) if isinstance(v, float) else v) for k, v in asdict(st).items()}
