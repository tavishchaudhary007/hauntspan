"""Spec lab-call-speed SP-1: per-request stage timing for the lab, so every speed change is measured the same way.

A StageTimer collects seconds per named stage (names with a dot, e.g. "mt.unet") and the first time of a few marks
("first_audio", "first_frame"). The request being rendered is carried in a contextvar, and CtxPool copies the context into
its worker threads, so a stage inside a GPU thread lands on the right request. Without an active timer every call is a
no-op, so the model code can be timed without knowing whether it is being measured. Never logs text, tokens or voices.
"""
from __future__ import annotations

import concurrent.futures as cf
import contextlib
import contextvars
import threading
import time

_current: contextvars.ContextVar["StageTimer | None"] = contextvars.ContextVar("lab_timer", default=None)
_sync = None            # a function that waits for the GPU, set by the real models; None on the PC


def set_sync(fn) -> None:
    """GPU work is asynchronous: with this set, a stage waits for the GPU at both ends, so the seconds are the stage's own."""
    global _sync
    _sync = fn


def _wait() -> None:
    if _sync is not None:
        try:
            _sync()
        except Exception:      # noqa: BLE001 - timing must never break a render
            pass


class StageTimer:
    def __init__(self, clock=time.perf_counter):
        self.clock = clock
        self.t0 = clock()
        self._lock = threading.Lock()
        self.totals: dict[str, float] = {}
        self.calls: dict[str, int] = {}
        self.marks: dict[str, float] = {}

    def add(self, name: str, seconds: float) -> None:
        with self._lock:
            self.totals[name] = self.totals.get(name, 0.0) + seconds
            self.calls[name] = self.calls.get(name, 0) + 1

    @contextlib.contextmanager
    def stage(self, name: str, sync: bool = True):
        """[sync] False: no GPU wait at either end (a CPU stage running next to GPU work, where a device-wide wait would distort both)."""
        if sync:
            _wait()
        t = self.clock()
        try:
            yield
        finally:
            if sync:
                _wait()
            self.add(name, self.clock() - t)

    def mark(self, name: str) -> None:
        """Seconds since this timer started, the first time only."""
        with self._lock:
            self.marks.setdefault(name, self.clock() - self.t0)

    def snapshot(self) -> dict:
        with self._lock:
            return {"sub": {k: round(v, 3) for k, v in sorted(self.totals.items())},
                    "calls": dict(sorted(self.calls.items())),
                    "marks": {k: round(v, 3) for k, v in self.marks.items()}}


def current() -> "StageTimer | None":
    return _current.get()


@contextlib.contextmanager
def active(timer: "StageTimer | None"):
    """Makes [timer] the request being timed in this thread (and in every pool task it submits)."""
    token = _current.set(timer)
    try:
        yield timer
    finally:
        _current.reset(token)


def stage(name: str, sync: bool = True):
    t = _current.get()
    return t.stage(name, sync) if t is not None else contextlib.nullcontext()


def mark(name: str) -> None:
    t = _current.get()
    if t is not None:
        t.mark(name)


class CtxPool(cf.ThreadPoolExecutor):
    """A ThreadPoolExecutor whose tasks run in a copy of the submitter's context (so the active timer follows the work)."""

    def submit(self, fn, /, *args, **kwargs):
        ctx = contextvars.copy_context()
        return super().submit(ctx.run, fn, *args, **kwargs)


def wrap_timed(obj, names: dict[str, str]) -> list[str]:
    """Wraps the callables [names] (attribute -> stage name) of [obj] so each call is a stage. Used on LivePortrait's own
    objects, whose code is not in this repo: a missing name is skipped, and the wrapped names are returned (and logged by the
    caller) so a renamed function shows up instead of silently losing its timing."""
    done = []
    for attr, name in names.items():
        fn = getattr(obj, attr, None)
        if not callable(fn) or getattr(fn, "_lab_timed", False):
            continue

        def make(f, n):
            def wrapper(*a, **k):
                with stage(n):
                    return f(*a, **k)
            wrapper._lab_timed = True
            return wrapper

        setattr(obj, attr, make(fn, name))
        done.append(attr)
    return done


def vram_peak_gb() -> float | None:
    try:
        import torch
        return round(torch.cuda.max_memory_allocated() / 1e9, 2) if torch.cuda.is_available() else None
    except Exception:      # noqa: BLE001
        return None


def reset_vram_peak() -> None:
    try:
        import torch
        if torch.cuda.is_available():
            torch.cuda.reset_peak_memory_stats()
    except Exception:      # noqa: BLE001
        pass
