"""Chatterbox speaker conditioning as a plain data file (spec lab-call-phone-cache PC-2, PC-6).

Chatterbox's own `Conditionals.save` uses torch.save (a pickle). The phone keeps this file and sends it to every new lab
session, so it must never be unpickled: the tensors go into one safetensors file (flat keys "t3.speaker_emb",
"gen.prompt_feat", ...) and the few scalar or empty fields into its JSON metadata.
"""
from __future__ import annotations

import json
from pathlib import Path

import numpy as np
from safetensors.numpy import load_file, save_file

FORMAT = "hauntspan-voice-conds-1"


def dump(parts: dict[str, dict], path: Path) -> Path:
    """[parts] = {"t3": {...}, "gen": {...}}; values are numpy arrays, None, or plain numbers / strings."""
    arrays: dict[str, np.ndarray] = {}
    scalars: dict[str, object] = {}
    for group, fields in parts.items():
        for name, v in fields.items():
            key = f"{group}.{name}"
            if isinstance(v, np.ndarray):
                arrays[key] = np.ascontiguousarray(v)
            elif v is None or isinstance(v, (bool, int, float, str)):
                scalars[key] = v
            else:
                raise TypeError(f"{key}: {type(v).__name__} is not plain data")
    save_file(arrays, str(path), metadata={"format": FORMAT, "scalars": json.dumps(scalars)})
    return path


def load(path: Path) -> dict[str, dict]:
    from safetensors import safe_open

    with safe_open(str(path), framework="numpy") as f:
        meta = f.metadata() or {}
    if meta.get("format") != FORMAT:
        raise ValueError("not a voice_conds file")
    out: dict[str, dict] = {}
    for key, arr in load_file(str(path)).items():
        g, n = key.split(".", 1)
        out.setdefault(g, {})[n] = arr
    for key, v in json.loads(meta.get("scalars", "{}")).items():
        g, n = key.split(".", 1)
        out.setdefault(g, {})[n] = v
    return out


def from_chatterbox(conds) -> dict[str, dict]:
    """Chatterbox Conditionals -> plain parts (tensors to numpy on the CPU)."""
    import torch

    def plain(v):
        return v.detach().cpu().numpy() if torch.is_tensor(v) else v

    return {"t3": {k: plain(v) for k, v in conds.t3.__dict__.items()}, "gen": {k: plain(v) for k, v in conds.gen.items()}}


def to_chatterbox(parts: dict[str, dict], device: str = "cuda"):
    """Plain parts -> Chatterbox Conditionals on [device]."""
    import torch
    from chatterbox.models.t3.modules.cond_enc import T3Cond
    from chatterbox.tts import Conditionals

    def tensor(v):
        return torch.from_numpy(np.array(v)) if isinstance(v, np.ndarray) else v

    t3 = T3Cond(**{k: tensor(v) for k, v in parts["t3"].items()})
    return Conditionals(t3, {k: tensor(v) for k, v in parts["gen"].items()}).to(device)
