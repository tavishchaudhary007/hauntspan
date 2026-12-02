"""Head motion for the lab (spec future-self-realistic FR-A.3): LivePortrait (KwaiVGI, MIT code;
its InsightFace detection models are for non-commercial research only, see third_party/NOTICE.md).

Footage recorded while the user reads the voice script drives each aged face (spec future-self-v2
FSV2-4): it is cut into 2 to 4 s segments and stitched in random order, none repeated within 30 s. Paste-back keeps the whole portrait, so head and hair move over the real
shoulders.
"""
from __future__ import annotations

import random
import subprocess
import sys
import time
from pathlib import Path

import flags
import source_cache
import timing

FPS = 25
NO_REPEAT_S = 30.0          # a segment is never played again within this many seconds (FSV2-4.2)
SEGMENT_MIN_S, SEGMENT_MAX_S = 2.0, 4.0
XFADE_S = 0.25
# Older, declining selves move slower and with damped amplitude (FSV2-4.4).
PROFILE_AMPLITUDE = {"declining": 0.7, "healthy": 1.0}
PROFILE_SPEED = {"declining": 0.85, "healthy": 1.0}


def cut_segments(total_s: float, rng: random.Random) -> list[tuple[float, float]]:
    """Cuts [total_s] seconds of footage into 2 to 4 s segments: [(start, length)]. The last piece may
    be shorter than 2 s, and is merged into the one before it."""
    out: list[tuple[float, float]] = []
    t = 0.0
    while t < total_s - 1e-9:
        length = min(rng.uniform(SEGMENT_MIN_S, SEGMENT_MAX_S), total_s - t)
        out.append((t, length))
        t += length
    if len(out) > 1 and out[-1][1] < SEGMENT_MIN_S:
        s, l = out.pop()
        ps, pl = out[-1]
        out[-1] = (ps, pl + l)
    return out


class SegmentScheduler:
    """Picks the next segment at random, never one that played within [no_repeat_s] seconds. When the
    footage is too short to guarantee that, it takes the one played longest ago. When a [pose_distance]
    function is given, among the allowed segments it prefers the one whose first head pose is closest
    to the last pose of the segment before (a crossfade at matched head poses)."""

    def __init__(self, segments: list[tuple[float, float]], rng: random.Random | None = None,
                 no_repeat_s: float = NO_REPEAT_S, pose_distance=None):
        if not segments:
            raise ValueError("no segments")
        self.segments = segments
        self.rng = rng or random.Random()
        self.no_repeat_s = no_repeat_s
        self.pose_distance = pose_distance
        self.clock = 0.0                      # seconds of output so far
        self.last_played: dict[int, float] = {}   # index -> clock when it started
        self.previous: int | None = None

    def next(self) -> tuple[int, float, float]:
        """(index, start, length) of the next segment; advances the clock."""
        ok = [i for i in range(len(self.segments)) if i != self.previous
              and (i not in self.last_played or self.clock - self.last_played[i] >= self.no_repeat_s)]
        if not ok:
            pool = [i for i in range(len(self.segments)) if i != self.previous] or [0]
            ok = [min(pool, key=lambda i: self.last_played.get(i, -1.0))]
        if self.pose_distance is not None and self.previous is not None and len(ok) > 1:
            ok.sort(key=lambda i: self.pose_distance(self.previous, i))
            pick = ok[self.rng.randrange(min(3, len(ok)))]       # random among the 3 closest
        else:
            pick = self.rng.choice(ok)
        start, length = self.segments[pick]
        self.last_played[pick] = self.clock
        self.previous = pick
        self.clock += length
        return pick, start, length

    def plan(self, seconds: float) -> list[tuple[int, float, float]]:
        out: list[tuple[int, float, float]] = []
        while sum(l for _, _, l in out) < seconds:
            out.append(self.next())
        return out


def build_driver(src: Path, plan: list[tuple[int, float, float]], out: Path, speed: float = 1.0) -> Path:
    """Stitches the planned segments of [src] into one driving video with a short crossfade between them.
    [speed] below 1 plays it slower (the declining self)."""
    inputs, filters = [], []
    for k, (_, start, length) in enumerate(plan):
        inputs += ["-ss", f"{start:.3f}", "-t", f"{length:.3f}", "-i", str(src)]
        filters.append(f"[{k}:v]fps={FPS},setpts=PTS-STARTPTS,format=yuv420p[v{k}]")
    last, acc = "v0", plan[0][2]
    for k in range(1, len(plan)):
        fade = min(XFADE_S, plan[k][2] / 2, acc / 2)
        acc += plan[k][2] - fade
        filters.append(f"[{last}][v{k}]xfade=transition=fade:duration={fade:.3f}:offset={acc - plan[k][2]:.3f}[x{k}]")
        last = f"x{k}"
    if speed != 1.0:
        filters.append(f"[{last}]setpts=PTS/{speed:.3f}[vs]")
        last = "vs"
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", *inputs, "-filter_complex", ";".join(filters), "-map", f"[{last}]",
                    "-an", "-c:v", "libx264", "-pix_fmt", "yuv420p", str(out)], check=True)
    return out


OPEN_RATIO_DEFAULT = 0.35
# tune on first GPU run: how far the brow keypoints (LivePortrait indices 1 and 2) move in y for a full raise, and its sign.
BROW_Y = -0.012
BROW_KEYPOINTS = (1, 2)


def rotation_matrices(pitch, yaw, roll):
    """(n, 3, 3) from degrees, the same maths as LivePortrait's src.utils.camera.get_rotation_matrix."""
    import numpy as np

    p, y, r = (np.radians(np.asarray(a, dtype=np.float64)) for a in (pitch, yaw, roll))
    o, z = np.ones_like(p), np.zeros_like(p)
    rx = np.stack([o, z, z, z, np.cos(p), -np.sin(p), z, np.sin(p), np.cos(p)], -1).reshape(-1, 3, 3)
    ry = np.stack([np.cos(y), z, np.sin(y), z, o, z, -np.sin(y), z, np.cos(y)], -1).reshape(-1, 3, 3)
    rz = np.stack([np.cos(r), -np.sin(r), z, np.sin(r), np.cos(r), z, z, z, o], -1).reshape(-1, 3, 3)
    return (rz @ ry @ rx).transpose(0, 2, 1)


def build_template(track, open_ratio: float, rotation=rotation_matrices) -> dict:
    """LivePortrait driving template (what a .pkl driving path loads) from a life.Track. With relative motion only the
    differences from frame 0 matter: head rotation from the track, brows as a y offset on keypoints 1 and 2, eye openness
    through c_eyes_lst (open_ratio x track.eye). Translation, scale and the other keypoints stay neutral."""
    import numpy as np

    R = rotation(track.pitch, track.yaw, track.roll).astype(np.float32)
    motion = []
    for i in range(track.n):
        exp = np.zeros((1, 21, 3), np.float32)
        for k in BROW_KEYPOINTS:
            exp[0, k, 1] = BROW_Y * float(track.brow[i])
        motion.append({"scale": np.ones((1, 1), np.float32), "R": R[i].reshape(1, 3, 3), "exp": exp,
                       "t": np.zeros((1, 3), np.float32), "kp": np.zeros((1, 21, 3), np.float32),
                       "x_s": np.zeros((1, 21, 3), np.float32)})
    eyes = [np.full((1, 2), open_ratio * float(e), np.float32) for e in track.eye]
    lips = [np.zeros((1, 1), np.float32) for _ in range(track.n)]
    return {"n_frames": track.n, "output_fps": track.fps, "motion": motion, "c_eyes_lst": eyes, "c_lip_lst": lips}


def probe_seconds(video: Path) -> float:
    r = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", str(video)],
                       capture_output=True, text=True, check=True)
    return float(r.stdout.strip())

class Animator:
    """LivePortrait kept loaded on the GPU in FP16."""

    def __init__(self, liveportrait_dir: Path):
        sys.path.insert(0, str(liveportrait_dir))
        from src.config.argument_config import ArgumentConfig     # noqa: E402  (LivePortrait's own code)
        from src.config.crop_config import CropConfig             # noqa: E402
        from src.config.inference_config import InferenceConfig   # noqa: E402
        from src.live_portrait_pipeline import LivePortraitPipeline  # noqa: E402

        def partial(cls, kw):
            return cls(**{k: v for k, v in kw.items() if hasattr(cls, k)})

        self.ArgumentConfig = ArgumentConfig
        base = ArgumentConfig(flag_use_half_precision=True).__dict__
        self.pipeline = LivePortraitPipeline(inference_cfg=partial(InferenceConfig, base), crop_cfg=partial(CropConfig, base))
        self._instrument()
        self._install_source_cache()

    # LivePortrait's own steps as substages of lp.execute (spec lab-call-speed SP-1). Its code lives in the Colab clone, not here:
    # a name the pinned commit does not have is skipped, and the line below says which were wrapped and which were not.
    _STEPS = {
        "cropper": {"crop_source_image": "lp.source_crop", "crop_driving_video": "lp.driving_crop"},
        "live_portrait_wrapper": {"prepare_source": "lp.source_prep", "extract_feature_3d": "lp.appearance", "get_kp_info": "lp.kp_info",
                                  "warp_decode": "lp.warp_decode", "stitching": "lp.stitch", "retarget_eye": "lp.retarget_eye",
                                  "retarget_lip": "lp.retarget_lip", "parse_output": "lp.parse_output"},
    }
    _MODULE_STEPS = {"paste_back": "lp.pasteback", "prepare_paste_back": "lp.pasteback_mask", "images2video": "lp.write_video",
                     "load_video": "lp.load_video"}

    def _install_source_cache(self) -> None:
        """Spec lab-call-speed SP-3: LivePortrait's per-source-image work once per face (flag source_cache, read on every call)."""
        try:
            import src.live_portrait_pipeline as lpp
        except Exception:      # noqa: BLE001 - the cache is optional
            lpp = None
        self.source_cache, done, missing = source_cache.install(self.pipeline, lpp, lambda: flags.get("source_cache"))
        print(f"[source-cache] wrapped: {done}; not found: {missing}", flush=True)

    def check_source_cache(self, face: Path, track, workdir: Path) -> dict:
        """Renders [face] with [track] three times (cache off; cache on, computing; cache on, reusing) and compares the frames: a
        difference means the cache changed the output. Local self-check for the benchmark cell; leaves the flag as it was."""
        import cv2
        import numpy as np

        def frames(p: Path):
            cap, out = cv2.VideoCapture(str(p)), []
            while True:
                ok, f = cap.read()
                if not ok:
                    break
                out.append(f.astype(np.int16))
            cap.release()
            return out

        prev = flags.get("source_cache")
        runs = []
        try:
            self.source_cache.clear()
            for label, on in (("off", False), ("on_first", True), ("on_reused", True)):
                flags.update({"source_cache": on})
                path = workdir / f"cmp_{label}.mp4"
                t0 = time.perf_counter()
                self.animate_track(face, track, path)
                runs.append((label, time.perf_counter() - t0, frames(path)))
        finally:
            flags.update({"source_cache": prev})

        def diff(a, b):
            n = min(len(a), len(b))
            d = [np.abs(a[i] - b[i]) for i in range(n)]
            return {"frames": n, "same_frame_count": len(a) == len(b), "max_abs": int(max(x.max() for x in d)),
                    "mean_abs": round(float(np.mean([x.mean() for x in d])), 4)}

        return {"seconds": {label: round(s, 2) for label, s, _ in runs},
                "off_vs_on_first": diff(runs[0][2], runs[1][2]), "off_vs_on_reused": diff(runs[0][2], runs[2][2]),
                "cache": self.source_cache.stats()}

    def _instrument(self) -> None:
        wrapped, missing = [], []
        for owner, names in self._STEPS.items():
            obj = getattr(self.pipeline, owner, None)
            got = timing.wrap_timed(obj, names)
            wrapped += [f"{owner}.{a}" for a in got]
            missing += [f"{owner}.{a}" for a in names if a not in got]
        try:
            import src.live_portrait_pipeline as lpp
            got = timing.wrap_timed(lpp, self._MODULE_STEPS)
            wrapped += [f"pipeline.{a}" for a in got]
            missing += [f"pipeline.{a}" for a in self._MODULE_STEPS if a not in got]
        except Exception as e:      # noqa: BLE001 - timing is optional
            missing.append(f"module ({type(e).__name__})")
        print(f"[timing] LivePortrait substages wrapped: {wrapped}; not found: {missing}", flush=True)

    def animate(self, face: Path, driving: Path, seconds: float, out: Path, profile: str = "healthy") -> Path:
        work = out.parent / f"lp_{out.stem}"
        work.mkdir(exist_ok=True)
        drv = self._driver(driving, work / "driver.mp4", seconds, profile)
        args = self.ArgumentConfig(
            source=str(face), driving=str(drv), output_dir=str(work),
            flag_crop_driving_video=True, flag_pasteback=True, flag_do_crop=True,
            flag_use_half_precision=True, driving_option="pose-friendly", animation_region="all",
            flag_normalize_lip=True, driving_multiplier=PROFILE_AMPLITUDE.get(profile, 1.0),
        )
        with timing.stage("lp.execute"):
            self.pipeline.execute(args)
        with timing.stage("lp.finish"):
            return self._finish(work, out)

    @staticmethod
    def _finish(work: Path, out: Path) -> Path:
        made = next(p for p in work.glob("*--*.mp4") if not p.name.endswith("_concat.mp4"))
        made.replace(out)
        for p in work.glob("*"):
            p.unlink(missing_ok=True)
        work.rmdir()
        return out

    # ------------------------------------------------------------------ generated motion (spec real-call-realism RR-2)

    def animate_track(self, face: Path, track, out: Path) -> Path:
        """LivePortrait driven by a generated motion template instead of footage: eye retargeting (blinks), stitching and
        paste-back onto the whole frame. GPU only; not run in tests."""
        import pickle

        work = out.parent / f"lp_{out.stem}"
        work.mkdir(exist_ok=True)
        with timing.stage("lp.open_ratio"):
            ratio = self.open_ratio(face)
        with timing.stage("lp.template"):
            template = build_template(track, ratio, self._rotation_fn())
        pkl = work / "track.pkl"
        with pkl.open("wb") as f:
            pickle.dump(template, f)
        args = self.ArgumentConfig(
            source=str(face), driving=str(pkl), output_dir=str(work),
            flag_pasteback=True, flag_do_crop=True, flag_stitching=True, flag_relative_motion=True,
            flag_eye_retargeting=True, flag_lip_retargeting=False, flag_normalize_lip=False, flag_crop_driving_video=False,
            flag_use_half_precision=True, driving_option="pose-friendly", animation_region="all", driving_multiplier=1.0,
        )
        with timing.stage("lp.execute"):
            self.pipeline.execute(args)
        with timing.stage("lp.finish"):
            return self._finish(work, out)

    def open_ratio(self, face: Path) -> float:
        """How open the source's eyes are, from LivePortrait's own landmark ratio on the source crop. [OPEN_RATIO_DEFAULT]
        when anything about it fails. Unverified on the pinned commit: check on the first GPU run."""
        try:
            import cv2
            import numpy as np
            cropper = self.pipeline.cropper
            rgb = cv2.cvtColor(cv2.imread(str(face)), cv2.COLOR_BGR2RGB)
            info = cropper.crop_source_image(rgb, cropper.crop_cfg)
            eyes, _ = self.pipeline.live_portrait_wrapper.calc_ratio([info["lmk_crop"]])
            return float(np.clip(np.mean(eyes), 0.15, 0.6))
        except Exception:    # noqa: BLE001
            return OPEN_RATIO_DEFAULT

    @staticmethod
    def _rotation_fn():
        """LivePortrait's own get_rotation_matrix when it imports, else the numpy copy of it."""
        try:
            import torch
            from src.utils.camera import get_rotation_matrix

            def lp(pitch, yaw, roll):
                f = lambda a: torch.tensor(a, dtype=torch.float32)
                return get_rotation_matrix(f(pitch), f(yaw), f(roll)).cpu().numpy().reshape(-1, 3, 3)
            return lp
        except Exception:    # noqa: BLE001
            return rotation_matrices

    def _driver(self, footage: Path, out: Path, seconds: float, profile: str) -> Path:
        rng = random.Random()
        segments = cut_segments(probe_seconds(footage), rng)
        speed = PROFILE_SPEED.get(profile, 1.0)
        # A slower driver needs more footage to fill the same loop.
        plan = SegmentScheduler(segments, rng).plan(seconds * speed)
        return build_driver(footage, plan, out, speed)

