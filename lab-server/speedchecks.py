"""Spec lab-call-speed Round 2 (tasks 15-18): the local checks the benchmark cell runs on Colab or Modal (POST /selfcheck, names vae, pack,
matte, pipeline). Each measures the same inputs with the option off and on and reports seconds, peak VRAM and how far the pictures differ,
so an option is adopted only on a measured win. Nothing here runs in a call. These need a GPU; the PC tests only cover the small helpers."""
from __future__ import annotations

import statistics
import time
from pathlib import Path

import cv2
import numpy as np

import flags
import timing

COMPARE_DIR = Path("/tmp/hauntspan_compare")        # side-by-side pictures for the user to look at; delete after (they hold a face)


def _median(xs):
    return round(statistics.median(xs), 3) if xs else None


def _diff(a: np.ndarray, b: np.ndarray) -> dict:
    d = np.abs(a.astype(np.int16) - b.astype(np.int16))
    return {"max": int(d.max()), "mean": round(float(d.mean()), 4), "share_over_8": round(float((d > 8).mean()), 6)}


def check_vae(lips, batches=(8, 16, 32), runs: int = 3) -> dict:
    """Task 15. MuseTalk's decode_latents against the split decode with each option, on seeded dummy latents of the real shape (4 x 32 x 32):
    seconds (decode and copy apart for the split ones), peak VRAM above what was already held, first run apart (autotuning), and the
    8 bit pictures compared with MuseTalk's own (a difference of 0 is the aim). Options and cudnn.benchmark are restored afterwards."""
    torch = lips.torch
    dtype = lips.unet.model.dtype
    variants = {"musetalk": None, "split": set(), "split+channels_last": {"channels_last"}, "split+cudnn": {"cudnn"},
                "split+pinned": {"pinned"}, "split+channels_last+cudnn+pinned": {"channels_last", "cudnn", "pinned"}}
    saved_opts, saved_bench = getattr(lips, "_vae_opts", None), torch.backends.cudnn.benchmark
    out: dict = {"vae_dtype": str(lips.vae.vae.dtype), "unet_dtype": str(dtype), "runs": runs, "batches": {}}
    try:
        for n in batches:
            g = torch.Generator(device="cpu").manual_seed(n)
            pred = (torch.randn((n, 4, 32, 32), generator=g) * 0.8).to(device=lips.device, dtype=dtype)
            ref = None
            rows = {}
            for name, opts in variants.items():
                torch.backends.cudnn.benchmark = saved_bench
                lips._vae_opts = opts if opts is not None else set()
                try:
                    def once():
                        timer = timing.StageTimer()
                        with timing.active(timer), torch.no_grad():
                            torch.cuda.synchronize()
                            t = time.perf_counter()
                            res = (lips._vae_decode_split(pred) if opts is not None
                                   else list(lips.vae.decode_latents(pred.to(dtype=lips.vae.vae.dtype))))
                            torch.cuda.synchronize()
                            return time.perf_counter() - t, timer.snapshot()["sub"], np.stack([np.asarray(r) for r in res])
                    torch.cuda.empty_cache(); torch.cuda.reset_peak_memory_stats()
                    base_mem = torch.cuda.memory_allocated()
                    first, _, pics = once()
                    walls, subs = [], []
                    for _ in range(runs):
                        w, sub, pics = once()
                        walls.append(w); subs.append(sub)
                    row = {"first_run_s": round(first, 3), "median_s": _median(walls),
                           "decode_s": _median([s.get("mt.vae_decode", 0.0) for s in subs]) if opts is not None else None,
                           "copy_s": _median([s.get("mt.vae_copy", 0.0) for s in subs]) if opts is not None else None,
                           "peak_gb": round((torch.cuda.max_memory_allocated() - base_mem) / 1e9, 3)}
                    if ref is None:
                        ref = pics
                    else:
                        row["vs_musetalk"] = _diff(pics, ref)
                    rows[name] = row
                except Exception as e:      # noqa: BLE001 - one option failing must not hide the others
                    rows[name] = {"error": f"{type(e).__name__}: {str(e)[:120]}"}
            out["batches"][str(n)] = rows
    finally:
        lips._vae_opts, torch.backends.cudnn.benchmark = saved_opts, saved_bench
    return out


def _frames_of(video: Path, limit: int | None = None) -> list:
    cap = cv2.VideoCapture(str(video))
    out = []
    while limit is None or len(out) < limit:
        ok, f = cap.read()
        if not ok:
            break
        out.append(f)
    cap.release()
    return out


def _clip_diff(a_path: Path, b_path: Path) -> dict:
    """Frame by frame (so a long clip is never all in memory): the worst and the mean difference between two clips' decoded frames."""
    ca, cb = cv2.VideoCapture(str(a_path)), cv2.VideoCapture(str(b_path))
    worst, means, shares, n = 0, [], [], 0
    while True:
        oa, fa = ca.read()
        ob, fb = cb.read()
        if not (oa and ob):
            break
        d = _diff(fa, fb)
        worst = max(worst, d["max"]); means.append(d["mean"]); shares.append(d["share_over_8"]); n += 1
    counts = [int(ca.get(cv2.CAP_PROP_FRAME_COUNT)), int(cb.get(cv2.CAP_PROP_FRAME_COUNT))]
    ca.release(); cb.release()
    return {"frames_compared": n, "frame_counts": counts, "max": worst, "mean": round(float(np.mean(means)), 4) if means else None,
            "share_over_8_max": max(shares) if shares else None}


def check_pack(models, face, track, workdir, n: int = 25, runs: int = 3) -> dict:
    """Task 16, GPU pack: the CPU pack_frame and the GPU pack_frames_gpu on the same [n] frames and mattes: seconds and how far the packed
    frames differ (colour half and matte half apart)."""
    import composite as comp
    torch = models.lips.torch
    moving = models.animator.animate_track(face, track, workdir / "moving.mp4")
    frames = _frames_of(moving, n)
    mattes = [models.comp.mask(f) for f in frames]
    cpu_s, gpu_s = [], []
    for r in range(runs + 1):
        t = time.perf_counter(); cpu = [comp.pack_frame(f, m) for f, m in zip(frames, mattes)]; c = time.perf_counter() - t
        torch.cuda.synchronize(); t = time.perf_counter(); gpu = comp.pack_frames_gpu(frames, mattes, torch); torch.cuda.synchronize(); g = time.perf_counter() - t
        if r:                                     # the first round warms CUDA
            cpu_s.append(c); gpu_s.append(g)
    cpu_a, gpu_a = np.stack(cpu), np.stack(gpu)
    w = comp.W
    # Colour only shows where the matte lets it through (the app multiplies colour by the matte): the difference there, matte-weighted.
    m = cpu_a[:, :, w:, 0].astype(np.float32) / 255.0
    d = np.abs(cpu_a[:, :, :w].astype(np.int16) - gpu_a[:, :, :w].astype(np.int16)).max(axis=3).astype(np.float32)
    seen = d * m
    inside = m > 0.5
    visible = {"max_seen": int(round(float(seen.max()))), "mean_seen": round(float(seen.sum() / max(m.sum(), 1e-6)), 4),
               "share_over_8_inside_person": round(float((d[inside] > 8).mean()) if inside.any() else 0.0, 6)}
    return {"frames": len(frames), "cpu_s": _median(cpu_s), "gpu_s": _median(gpu_s),
            "colour_diff": _diff(cpu_a[:, :, :w], gpu_a[:, :, :w]), "colour_diff_visible": visible,
            "matte_diff": _diff(cpu_a[:, :, w:], gpu_a[:, :, w:])}


def check_matte(models, face, track, workdir, voice) -> dict:
    """Task 16, matte cache: a lip-synced sentence packed with the matte of each idle-loop frame (cached) and with a fresh matte of each
    lip-synced frame. Reports the matte difference, and writes side-by-side pictures (cached, fresh, difference x4) of the frames
    where they differ most to /tmp/hauntspan_compare. Look at mouth, jaw, hair and the silhouette there, then delete the folder."""
    import composite as comp
    moving = models.animator.animate_track(face, track, workdir / "moving.mp4")
    wav = models.tts("The matte check line, a few words to move the mouth.", voice, "healthy", workdir / "c.wav")
    lips = models.lips
    av = lips._avatar(moving)
    n = len(av.frames)
    frames = list(lips._lip_frames(moving, 0.0, wav))
    cached_u8 = models.comp.loop_mattes(moving)
    cached = [cached_u8[i % len(cached_u8)].astype(np.float32) / 255 for i in range(len(frames))]
    fresh = [models.comp.mask(f) for f in frames]
    per = [float(np.abs(a - b).mean()) for a, b in zip(cached, fresh)]
    edge = [float((np.abs(a - b) > 0.1).mean()) for a, b in zip(cached, fresh)]
    worst = sorted(range(len(frames)), key=lambda i: -per[i])[:3]
    COMPARE_DIR.mkdir(parents=True, exist_ok=True)
    paths = []
    for i in worst:
        a, b = comp.pack_frame(frames[i], cached[i]), comp.pack_frame(frames[i], fresh[i])
        d = np.clip(np.abs(a.astype(np.int16) - b.astype(np.int16)) * 4, 0, 255).astype(np.uint8)
        p = COMPARE_DIR / f"matte_{i:03d}.png"
        small = lambda x: cv2.resize(x, (x.shape[1] // 2, x.shape[0] // 2))      # noqa: E731
        cv2.imwrite(str(p), np.concatenate([small(a), small(b), small(d)], axis=0))
        paths.append(str(p))
    return {"frames": len(frames), "loop_frames": n, "matte_mean_abs_diff_median": round(statistics.median(per), 5),
            "matte_mean_abs_diff_max": round(max(per), 5), "share_of_pixels_differing_over_0.1_max": round(max(edge), 5),
            "cached_matte_ram_mb": round(sum(m.nbytes for m in cached_u8) / 1e6, 1),
            "side_by_side": paths, "note": "rows: cached matte, fresh matte, difference x4; delete the folder after looking"}


CONFIGS = {
    "video (now)": {"frame_queue": False, "overlap_composite": False, "matte_cache": False, "gpu_pack": False},
    "queue": {"frame_queue": True, "overlap_composite": False, "matte_cache": False, "gpu_pack": False},
    "queue+overlap": {"frame_queue": True, "overlap_composite": True, "matte_cache": False, "gpu_pack": False},
    "queue+overlap+matte": {"frame_queue": True, "overlap_composite": True, "matte_cache": True, "gpu_pack": False},
    "queue+overlap+matte+gpu_pack": {"frame_queue": True, "overlap_composite": True, "matte_cache": True, "gpu_pack": True},
}


def check_pipeline(models, face, track, workdir, voice, runs: int = 3) -> dict:
    """Tasks 16-18 together: one sentence lip-synced and packed with each config, the first run (cold: avatar and caches) apart from the
    median of [runs] warm runs. Seconds, sub-stage seconds of the last run, peak VRAM, the process RAM, and how far each clip's frames
    are from the 'video (now)' clip. The saving of a config is its median against the one before it: they are not added up."""
    import resource
    torch = models.lips.torch
    moving = models.animator.animate_track(face, track, workdir / "moving.mp4")
    wav = models.tts("This is the pipeline check line, long enough for a few seconds of talking.", voice, "healthy", workdir / "p.wav")
    saved = flags.snapshot()
    res: dict = {"audio_s": round(models.duration(wav), 2), "runs": runs, "configs": {}}
    ref_clip = None
    try:
        for name, fl in CONFIGS.items():
            flags.update(fl)
            walls, last_sub = [], {}
            clip = workdir / f"pipe_{len(res['configs'])}.mp4"
            torch.cuda.empty_cache(); torch.cuda.reset_peak_memory_stats()
            first = None
            for r in range(runs + 1):
                timer = timing.StageTimer()
                with timing.active(timer):
                    torch.cuda.synchronize(); t = time.perf_counter()
                    models.lipsync_pack(moving, 0.0, wav, clip)
                    torch.cuda.synchronize(); w = time.perf_counter() - t
                last_sub = timer.snapshot()["sub"]
                if r == 0:
                    first = round(w, 3)
                else:
                    walls.append(w)
            row = {"first_run_s": first, "median_s": _median(walls), "sub": last_sub,
                   "peak_vram_gb": round(torch.cuda.max_memory_allocated() / 1e9, 2),
                   "process_ram_mb": round(resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024)}
            if ref_clip is None:
                ref_clip = clip
            else:
                row["vs_video"] = _clip_diff(clip, ref_clip)
            res["configs"][name] = row
    finally:
        flags.update(saved)
    return res
