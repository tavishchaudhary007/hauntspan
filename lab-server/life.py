"""Idle life for the lab (spec real-call-realism RR-2): a procedural motion track, pure numpy.

One value per frame for head yaw / pitch / roll (degrees), eye openness (1 open .. 0 closed), brow raise (0..1) and
breathing (fraction of the picture height). motion.Animator.animate_track turns it into a LivePortrait template;
composite.Compositor stretches the frame by the breathing value. Seeded, so a re-render is the same.
"""
from __future__ import annotations

from dataclasses import dataclass, field

import numpy as np

FPS = 25
YAW_MAX, PITCH_MAX, ROLL_MAX = 2.0, 2.0, 1.0      # degrees, noise and nod together
NOD_DEG = 0.6
NOD_LEN_S = 0.5
NOD_GAP_S = 2.0
BLINK_GAP_S = (2.5, 6.0)
BLINK_LEN_S = (0.12, 0.18)
BLINK_DOUBLE_P = 0.15
BLINK_DOUBLE_GAP_S = 0.08
BLINK_AVOID_S = 0.15
BREATH_PEAK = (0.003, 0.005)                       # share of the height; the old self breathes smaller and slower
BREATH_PERIOD_S = (4.0, 5.0)
QUESTION_BROW_S = 1.0


def _fade(f: np.ndarray) -> np.ndarray:
    return f * f * f * (f * (f * 6 - 15) + 10)


def _gradient(x: np.ndarray, grads: np.ndarray, wrap: bool) -> np.ndarray:
    """1D gradient noise at positions [x], bounded to -1..1."""
    i = np.floor(x).astype(int)
    f = x - i
    k = len(grads)
    g0 = grads[i % k] if wrap else grads[i]
    g1 = grads[(i + 1) % k] if wrap else grads[i + 1]
    v = (1 - _fade(f)) * g0 * f + _fade(f) * g1 * (f - 1)
    return np.tanh(3.0 * v)        # |v| < 0.5, so this stays in -1..1 and fills the range better


def periodic_noise(n: int, cells: int, rng: np.random.Generator, extra: int = 0) -> np.ndarray:
    """Smooth noise over [n] frames that wraps: the value at index n (reached with [extra] >= 1) equals index 0."""
    grads = rng.uniform(-1, 1, max(1, cells))
    return _gradient(max(1, cells) * np.arange(n + extra) / n, grads, True)


def noise(n: int, rng: np.random.Generator, cells: int = 1) -> np.ndarray:
    """Smooth noise over [n] frames that does not wrap (speech clips)."""
    cells = max(1, cells)
    grads = rng.uniform(-1, 1, cells + 1)
    return _gradient(cells * np.arange(n) / max(1, n - 1) * 0.999999, grads, False)


def energy_peaks(samples: np.ndarray, sr: int) -> list[float]:
    """Stressed syllables: local maxima of the 20 ms RMS above its 70th percentile, at least 0.25 s apart (seconds)."""
    h = max(1, int(sr * 0.02))
    n = len(samples) // h
    if n < 3:
        return []
    env = np.sqrt(np.mean(np.asarray(samples[: n * h], dtype=np.float64).reshape(n, h) ** 2, axis=1))
    thr = np.percentile(env, 70)
    cand = [i for i in range(1, n - 1) if env[i] > thr and env[i] >= env[i - 1] and env[i] > env[i + 1]]
    keep: list[int] = []
    for i in sorted(cand, key=lambda i: -env[i]):
        if all(abs(i - j) * 0.02 >= 0.25 for j in keep):
            keep.append(i)
    return sorted((i + 0.5) * 0.02 for i in keep)


def blinks(duration: float, rng: np.random.Generator, avoid=(), loop: bool = False) -> list[tuple[float, float, bool]]:
    """[(start, length, double)]: gaps of 2.5 to 6 s between starts, 120 to 180 ms long, 15% double. A blink that would
    fall within 150 ms of an [avoid] time is moved later. In a loop none crosses the end."""
    out: list[tuple[float, float, bool]] = []
    t = float(rng.uniform(1.0 if loop else 0.3, 3.0))
    tail = 0.3 if loop else 0.05
    while True:
        length = float(rng.uniform(*BLINK_LEN_S))
        double = bool(rng.random() < BLINK_DOUBLE_P)
        span = 2 * length + BLINK_DOUBLE_GAP_S if double else length
        for _ in range(40):
            if not any(t - BLINK_AVOID_S < p < t + span + BLINK_AVOID_S for p in avoid):
                break
            t += 0.1
        if t + span > duration - tail:
            return out
        out.append((t, length, double))
        t += float(rng.uniform(*BLINK_GAP_S))


def nods(peaks, min_gap: float = NOD_GAP_S) -> list[float]:
    """The peaks that get a nod: at most one per [min_gap] seconds."""
    out: list[float] = []
    for p in sorted(peaks):
        if not out or p - out[-1] >= min_gap:
            out.append(float(p))
    return out


@dataclass
class Track:
    fps: int
    seed: int
    strength: float
    loop: bool
    yaw: np.ndarray
    pitch: np.ndarray
    roll: np.ndarray
    eye: np.ndarray
    brow: np.ndarray
    breath: np.ndarray
    blink_events: list = field(default_factory=list)
    nod_times: list = field(default_factory=list)
    breath_period_s: float = 4.0
    # Every channel one frame past the last, for a loop: it must equal frame 0.
    closing: dict = field(default_factory=dict)

    @property
    def n(self) -> int:
        return len(self.yaw)

    def meta(self) -> dict:
        """What call_meta.json records for this track."""
        return {"seed": self.seed, "strength": round(self.strength, 3), "fps": self.fps, "frames": self.n, "loop": self.loop,
                "head_deg_max": {"yaw": YAW_MAX, "pitch": PITCH_MAX, "roll": ROLL_MAX},
                "breath_period_s": round(self.breath_period_s, 2),
                "breath_peak_pct": round(float(self.breath.max()) * 100, 3), "blinks": len(self.blink_events), "nods": len(self.nod_times)}


def track(seconds: float, fps: int, seed: int, strength: float = 0.0, peaks=(), question: bool = False, loop: bool = False) -> Track:
    """The motion for one clip. [strength] is the aged-voice strength (an older self moves a little less and breathes
    slower). [peaks] are stressed-syllable times (nods, and no blink near them). [question] raises the brows at the start.
    [loop]: the last frame flows into frame 0 (wrapping noise, whole breath cycles, no blink across the end)."""
    rng = np.random.default_rng(seed)
    n = max(2, int(round(seconds * fps)))
    m = n + 1                                  # one frame past the end, to check the seam
    t = np.arange(m) / fps
    amp = 1.0 - 0.3 * strength
    cells = max(1, int(round(seconds / 2.0)))
    if loop:
        chans = [periodic_noise(n, cells, rng, extra=1) for _ in range(3)]
    else:
        chans = [noise(m, rng, cells) for _ in range(3)]
    yaw = 1.9 * amp * chans[0]
    pitch = 1.35 * amp * chans[1]
    roll = 0.95 * amp * chans[2]

    nod_times = nods(peaks)
    for p in nod_times:
        u = (t - (p - NOD_LEN_S / 2)) / NOD_LEN_S
        inside = (u >= 0) & (u <= 1)
        pitch = pitch + np.where(inside, NOD_DEG * np.sin(np.pi * np.clip(u, 0, 1)) ** 2, 0.0)

    events = blinks(seconds, rng, avoid=peaks, loop=loop)
    eye = np.ones(m)
    for start, length, double in events:
        for s0 in ([start, start + length + BLINK_DOUBLE_GAP_S] if double else [start]):
            u = (t - s0) / length
            inside = (u >= 0) & (u < 1)
            eye = np.where(inside, np.minimum(eye, 1 - np.sin(np.pi * np.clip(u, 0, 1)) ** 2), eye)

    brow = np.zeros(m)
    if question:
        u = t / QUESTION_BROW_S
        brow = np.where(u < 1, np.sin(np.pi * np.clip(u, 0, 1)) ** 2, 0.0)

    period = BREATH_PERIOD_S[0] + (BREATH_PERIOD_S[1] - BREATH_PERIOD_S[0]) * strength
    if loop:
        period = seconds / max(1, round(seconds / period))     # whole cycles: 4 s for both futures in an 8 s loop
    peak = BREATH_PEAK[1] - (BREATH_PEAK[1] - BREATH_PEAK[0]) * strength
    breath = peak * 0.5 * (1 - np.cos(2 * np.pi * t / period))

    full = dict(yaw=yaw, pitch=pitch, roll=roll, eye=eye, brow=brow, breath=breath)
    return Track(fps=fps, seed=seed, strength=strength, loop=loop, blink_events=events, nod_times=nod_times,
                 breath_period_s=period, closing={k: float(v[n]) for k, v in full.items()} if loop else {},
                 **{k: v[:n].astype(np.float64) for k, v in full.items()})
