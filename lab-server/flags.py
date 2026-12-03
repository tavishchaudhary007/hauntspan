"""Spec lab-call-speed: the speed flags (lab.fp16, lab.nvenc, ...). Defaults come from the environment at start; the notebook's
benchmark cell can flip them at run time through the lab's local /flags route, so one Colab session compares a task off and on.
The route is not in the Worker's list, so the phone and the internet cannot reach it."""
from __future__ import annotations

import os
import threading

# name -> (environment variable, default). Each later task of lab-call-speed adds its own name here.
_DEFAULTS: dict[str, tuple[str, bool]] = {
    "fp16": ("LAB_FP16", True),                    # Chatterbox under float16 autocast (off = today's float32 voice)
    "source_cache": ("LAB_SOURCE_CACHE", True),    # LivePortrait source features once per face
    "fast_prep": ("LAB_FAST_PREP", True),          # batched face parsing and VAE encode (MuseTalk prep)
    "fast_detect": ("LAB_FAST_DETECT", True),      # face detection in several threads (LAB_DETECT_THREADS, default 4)
    "nvenc": ("LAB_NVENC", True),                  # h264_nvenc encode with libx264 fallback
    "mux_copy": ("LAB_MUX_COPY", True),            # MuseTalk's silent frames get their voice by copying the picture, not re-encoding it
    "overlap": ("LAB_OVERLAP", True),              # next sentence's voice made while this one is in lip sync (user decision 3 Dec: on without a benchmark)
    "idle_lipsync": ("LAB_IDLE_LIPSYNC", True),    # lip sync over the generated idle loop, no new word-timed motion per sentence (user decision 3 Dec)
    "avatar_prep": ("LAB_AVATAR_PREP", True),      # task 14: both futures' lip-sync avatars (detect, parse, VAE) made after setup, not on the first line
    "vae_fast": ("LAB_VAE_FAST", False),            # task 15: VAE decode split into decode and copy, with the options in LAB_VAE_OPTS (off until measured)
    "matte_cache": ("LAB_MATTE_CACHE", True),       # task 16: the cut-out matte of each idle-loop frame made once, not per line (on 4 Dec: -2.0 s, user saw no difference)
    "gpu_pack": ("LAB_GPU_PACK", False),            # task 16: resize, blur and pack the frames on the GPU (off until compared)
    "frame_queue": ("LAB_FRAME_QUEUE", True),       # task 17: lip-sync frames go to the compositor in memory, no intermediate video (on 4 Dec: -0.5 s, -0.8 GB VRAM, one lossy step fewer)
    "overlap_composite": ("LAB_OVERLAP_COMPOSITE", False),   # task 18: the compositor works on finished frames while MuseTalk makes the next batch
    "think_clips": ("LAB_THINK_CLIPS", True),      # a few silent "thinking" clips per future, played after the fillers while an answer renders
}

_lock = threading.Lock()
_values: dict[str, bool] = {}


def _truthy(v: str) -> bool:
    return v.strip().lower() in ("1", "true", "yes", "on")


def _load() -> None:
    for name, (env, default) in _DEFAULTS.items():
        raw = os.environ.get(env)
        _values[name] = default if raw is None or raw == "" else _truthy(raw)


_load()


def get(name: str) -> bool:
    with _lock:
        return _values[name]


def snapshot() -> dict[str, bool]:
    with _lock:
        return dict(_values)


def update(changes: dict) -> dict[str, bool]:
    """Sets known flags to booleans; raises KeyError for an unknown name and TypeError for a non-boolean."""
    for k, v in changes.items():
        if k not in _DEFAULTS:
            raise KeyError(k)
        if not isinstance(v, bool):
            raise TypeError(k)
    with _lock:
        _values.update(changes)
        return dict(_values)


def reset() -> None:
    with _lock:
        _load()

