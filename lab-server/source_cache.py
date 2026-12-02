"""Spec lab-call-speed SP-3 (task 3): LivePortrait's per-source-image work, done once per face instead of once per line.

Every answer line animates the same aged face (one per future and age bucket). LivePortrait (pinned 9b294b3) repeats, for that
unchanged image, on every call: crop_source_image (face detection and landmarks; `Animator.open_ratio` crops it a second time),
prepare_source, get_kp_info (keypoints), extract_feature_3d (the appearance feature volume) and prepare_paste_back (the full-size
paste-back mask). All of them are exact functions of the image, so their results are kept and handed back; the output is the one
LivePortrait would have computed. The frames of each line still go through detection, warping, stitching and paste-back as before.

LivePortrait's code is not in this repo, so the functions are wrapped by name (the same way timing.wrap_timed does). A name the
pinned commit does not have is skipped, and the caller logs which were wrapped. The `source_cache` flag is read on every call:
off means the original function runs, exactly as today.
"""
from __future__ import annotations

import hashlib
import threading
from collections import OrderedDict

import timing


def digest(*parts) -> str:
    """A short fingerprint of arrays, bytes and plain values (a different image gives a different key)."""
    h = hashlib.blake2b(digest_size=16)
    for p in parts:
        if hasattr(p, "tobytes") and hasattr(p, "shape"):
            h.update(repr((tuple(p.shape), str(getattr(p, "dtype", "")))).encode())
            h.update(p.tobytes())
        elif isinstance(p, (bytes, bytearray)):
            h.update(bytes(p))
        else:
            h.update(repr(p).encode())
        h.update(b"|")
    return h.hexdigest()


class SourceCache:
    """A small LRU of results keyed by the source, with hit and miss counts per function."""

    def __init__(self, enabled=lambda: True, limit: int = 48):
        self.enabled, self.limit = enabled, limit
        self._items: "OrderedDict[tuple, tuple]" = OrderedDict()      # key -> (value, keepalive)
        self._lock = threading.Lock()
        self.hits: dict[str, int] = {}
        self.misses: dict[str, int] = {}

    def memoize(self, owner, attr: str, name: str, key_fn, copy_fn=lambda v: v, keep_fn=lambda *a, **k: None) -> bool:
        """Wraps owner.attr. [key_fn](*args, **kwargs) -> a hashable key; a result of None is never kept; [copy_fn] gives each caller
        its own copy where the caller might change it in place; [keep_fn] returns an object to hold on to for as long as the entry
        lives (an id()-keyed argument must not be freed and its id reused). Returns False when the name does not exist."""
        fn = getattr(owner, attr, None)
        if not callable(fn) or getattr(fn, "_lab_cached", False):
            return False
        cache = self

        def wrapper(*args, **kwargs):
            if not cache.enabled():
                return fn(*args, **kwargs)
            key = (name, key_fn(*args, **kwargs))
            with cache._lock:
                if key in cache._items:
                    cache._items.move_to_end(key)
                    cache.hits[name] = cache.hits.get(name, 0) + 1
                    value = cache._items[key][0]
                    hit = True
                else:
                    hit = False
            if hit:
                t = timing.current()
                if t is not None:
                    t.add(f"lp.cache_hit.{name}", 0.0)          # shows as a call count in the timing table
                return copy_fn(value)
            value = fn(*args, **kwargs)
            if value is not None:
                with cache._lock:
                    cache.misses[name] = cache.misses.get(name, 0) + 1
                    cache._items[key] = (value, keep_fn(*args, **kwargs))
                    while len(cache._items) > cache.limit:
                        cache._items.popitem(last=False)
                return copy_fn(value)
            return value

        wrapper._lab_cached = True
        setattr(owner, attr, wrapper)
        return True

    def clear(self) -> None:
        with self._lock:
            self._items.clear()

    def stats(self) -> dict:
        with self._lock:
            return {"hits": dict(self.hits), "misses": dict(self.misses), "entries": len(self._items)}


def _clone_dict(d):
    """A copy of a dict of tensors (and plain values) that callers may change in place."""
    if not isinstance(d, dict):
        return d
    return {k: (v.clone() if hasattr(v, "clone") else v) for k, v in d.items()}


def _same_keys(*args, **kwargs):
    return None


def install(pipeline, pipeline_module, enabled) -> tuple[SourceCache, list[str], list[str]]:
    """Wraps LivePortrait's source-image functions on [pipeline] (its cropper and live_portrait_wrapper) and on its module
    ([pipeline_module]: prepare_paste_back). Returns (the cache, wrapped names, names not found)."""
    cache = SourceCache(enabled)
    cropper = getattr(pipeline, "cropper", None)
    wrapper = getattr(pipeline, "live_portrait_wrapper", None)
    plan = [
        # crop_source_image(img_rgb, crop_cfg) -> dict (crop, landmarks, the crop-to-original matrix) or None
        ("cropper", cropper, "crop_source_image", "crop", lambda img, cfg=None, *a, **k: digest(img, repr(cfg)),
         lambda v: dict(v) if isinstance(v, dict) else v, None),
        # prepare_source(img_crop_256x256) -> the input tensor; the SAME tensor comes back, so the id()-keyed steps below hit
        ("wrapper", wrapper, "prepare_source", "prep", lambda img, *a, **k: digest(img), None, None),
        # get_kp_info(I_s, flag_refine_info=...) -> dict of tensors; each caller gets its own clones
        ("wrapper", wrapper, "get_kp_info", "kp", lambda x, *a, **k: (id(x), repr(sorted(k.items()))), _clone_dict, lambda x, *a, **k: x),
        # extract_feature_3d(I_s) -> the appearance feature volume (read only afterwards)
        ("wrapper", wrapper, "extract_feature_3d", "feat", lambda x, *a, **k: id(x), None, lambda x, *a, **k: x),
        # prepare_paste_back(mask_crop, M_c2o, dsize) -> the full-size mask (read only afterwards)
        ("pipeline", pipeline_module, "prepare_paste_back", "pasteback_mask", lambda m, M, dsize=None, *a, **k: digest(m, M, dsize), None, None),
    ]
    done, missing = [], []
    for label, owner, attr, name, key_fn, copy_fn, keep_fn in plan:
        ok = owner is not None and cache.memoize(owner, attr, name, key_fn, copy_fn or (lambda v: v), keep_fn or (lambda *a, **k: None))
        (done if ok else missing).append(f"{label}.{attr}")
    return cache, done, missing
