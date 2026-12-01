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
from pathlib import Path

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
        self.pipeline.execute(args)
        made = next(p for p in work.glob("*--*.mp4") if not p.name.endswith("_concat.mp4"))
        made.replace(out)
        for p in work.glob("*"):
            p.unlink(missing_ok=True)
        work.rmdir()
        return out

    def _driver(self, footage: Path, out: Path, seconds: float, profile: str) -> Path:
        rng = random.Random()
        segments = cut_segments(probe_seconds(footage), rng)
        speed = PROFILE_SPEED.get(profile, 1.0)
        # A slower driver needs more footage to fill the same loop.
        plan = SegmentScheduler(segments, rng).plan(seconds * speed)
        return build_driver(footage, plan, out, speed)
