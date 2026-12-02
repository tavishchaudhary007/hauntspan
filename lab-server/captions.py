"""Word timings for the lab call's captions (spec future-self-live-captions LC-1.2).

faster-whisper with word_timestamps=True on the final voice audio. The app aligns these words to the script, so
the spelling (and names) come from the script and only the times from Whisper. Without faster-whisper this returns
an empty list and the app estimates the times instead.
"""
from __future__ import annotations

import json
import threading
from pathlib import Path

_model = None
_lock = threading.Lock()
_failed = False


def _load():
    global _model, _failed
    if _model is not None or _failed:
        return _model
    with _lock:
        if _model is None and not _failed:
            try:
                from faster_whisper import WhisperModel  # type: ignore
                _model = WhisperModel("base.en", device="cuda", compute_type="float16")
            except Exception:
                try:
                    from faster_whisper import WhisperModel  # type: ignore
                    _model = WhisperModel("base.en", device="cpu", compute_type="int8")
                except Exception:
                    _failed = True
    return _model


def available() -> bool:
    return _load() is not None


def words(audio: Path) -> list[dict]:
    """[{word, start, end}] in ms, or [] when Whisper is not installed or fails."""
    model = _load()
    if model is None:
        return []
    try:
        segments, _ = model.transcribe(str(audio), word_timestamps=True, beam_size=1, vad_filter=False)
        out = []
        for seg in segments:
            for w in seg.words or []:
                out.append({"word": w.word.strip(), "start": int(w.start * 1000), "end": int(w.end * 1000)})
        return out
    except Exception:
        return []


def save(audio: Path, out: Path) -> list[dict]:
    """Writes captions.json next to the clip and returns the words."""
    ws = words(audio)
    try:
        out.write_text(json.dumps(ws))
    except OSError:
        pass
    return ws
