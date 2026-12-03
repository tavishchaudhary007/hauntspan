"""Spec lab-call-speed tasks 17 and 18: frames go from the lip sync to the compositor without an intermediate video, and (flag
overlap_composite) the compositor works on finished frames while the lip sync makes the next batch.

Plain Python, no torch: a producer (an iterator of frames, run in the caller's thread) and one consumer thread joined by a bounded
queue, so memory cannot grow and the order of the frames is the order they were made in. Only one producer ever runs, so there is never
a second lip-sync operation. An error or a cancel in either side stops both and is raised to the caller; nothing is left running.
"""
from __future__ import annotations

import contextvars
import queue
import threading
from typing import Callable, Iterable

_END = object()


def run_overlapped(frames: Iterable, consume: Callable[[Iterable], object], maxsize: int = 8, check: Callable[[], None] | None = None):
    """Runs [consume](iterator of frames) in a thread while this thread pulls [frames] and puts them on a queue of [maxsize].
    [check] is called before each frame is put (it raises to cancel). Returns what [consume] returned."""
    q: queue.Queue = queue.Queue(maxsize=max(1, maxsize))
    stop = threading.Event()
    box: dict = {}

    def source():
        while True:
            try:
                item = q.get(timeout=0.2)
            except queue.Empty:
                if stop.is_set():
                    raise RuntimeError("the frame producer stopped")
                continue
            if item is _END:
                return
            yield item

    def work():
        try:
            box["result"] = consume(source())
        except BaseException as e:      # noqa: BLE001 - handed to the caller
            box["error"] = e
            stop.set()
            try:                         # free a producer blocked on a full queue
                while True:
                    q.get_nowait()
            except queue.Empty:
                pass

    t = threading.Thread(target=contextvars.copy_context().run, args=(work,), daemon=True, name="frame-consumer")
    t.start()
    try:
        for f in frames:
            if check is not None:
                check()
            while True:
                if "error" in box:
                    raise box["error"]
                try:
                    q.put(f, timeout=0.2)
                    break
                except queue.Full:
                    continue
        while True:
            if "error" in box:
                break
            try:
                q.put(_END, timeout=0.2)
                break
            except queue.Full:
                continue
    except BaseException:
        stop.set()
        raise
    finally:
        t.join(timeout=600)
    if "error" in box:
        raise box["error"]
    return box.get("result")


def run_sequential(frames: Iterable, consume: Callable[[Iterable], object], check: Callable[[], None] | None = None):
    """No overlap (task 17 alone): every frame is made first, then consumed, in order. Same result as run_overlapped."""
    kept = []
    for f in frames:
        if check is not None:
            check()
        kept.append(f)
    return consume(iter(kept))
