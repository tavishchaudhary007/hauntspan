"""Spec lab-call-speed SP-2 (task 6): Chatterbox under float16 autocast, with a float32 way out. Plain Python: torch is passed in as
functions, so the rules are tested on the PC; the GPU check is `CHECK = "fp16"` in cell 7d.

Chatterbox 0.1.2's `generate` calls three heavy things: `t3.inference` (the LLaMA token sampler, the "Sampling n/1000" bar),
`s3gen.inference` (flow matching and the vocoder) and the watermarker. T3 and S3Gen are the two worth float16 (never bf16: the T4
has none). The `fp16` flag is read on every line; off runs `generate` exactly as today. With it on, any error or any non-finite
sample in a line reruns that line in float32 (counted and logged), so a float16 problem costs time on that line, not the line.
"""
from __future__ import annotations

import contextlib


class Fp16Gate:
    def __init__(self, autocast, enabled=lambda: True, parts=("t3", "s3gen")):
        self.autocast, self.enabled, self.parts = autocast, enabled, tuple(parts)
        self.active = False
        self.fallbacks = 0
        self.last_reason: str | None = None

    def wrap(self, part: str, fn):
        """[fn] runs under autocast while a float16 line is active and [part] is one of the float16 parts, else as it is."""
        def wrapped(*args, **kwargs):
            if self.active and part in self.parts:
                with self.autocast():
                    return fn(*args, **kwargs)
            return fn(*args, **kwargs)
        wrapped._fp16_gate = True
        return wrapped

    def run(self, generate, finite):
        """generate() -> the audio; finite(audio) -> True when it has no NaN or infinity. Float16 when the flag is on, with the
        float32 rerun described above; the flag off (or no float16 part) is a plain call."""
        if not self.enabled() or not self.parts:
            return generate()
        self.active = True
        reason = None
        try:
            audio = generate()
            if finite(audio):
                return audio
            reason = "non-finite audio"
        except Exception as e:      # noqa: BLE001 - any float16 failure means: do this line in float32
            reason = type(e).__name__
        finally:
            self.active = False
        self.fallbacks += 1
        self.last_reason = reason
        print(f"[fp16] this line fell back to float32: {reason} (fallbacks so far {self.fallbacks})", flush=True)
        return generate()


def make_island(forward, autocast_off, to_float):
    """A forward that runs in float32 even inside autocast: its floating tensors are cast up first. [autocast_off]() is a context
    manager that disables autocast; [to_float](x) casts a tensor (and leaves anything else alone)."""
    def island(*args, **kwargs):
        with autocast_off():
            return forward(*[to_float(a) for a in args], **{k: to_float(v) for k, v in kwargs.items()})
    island._fp32_island = True
    return island


def resolve(root, dotted: str):
    """root.a.b for "a.b", or None when a name on the way is missing."""
    obj = root
    for part in dotted.split("."):
        obj = getattr(obj, part, None)
        if obj is None:
            return None
    return obj


def parse_islands(text: str | None) -> list[str]:
    return [p.strip() for p in (text or "").split(",") if p.strip()]


null_context = contextlib.nullcontext
