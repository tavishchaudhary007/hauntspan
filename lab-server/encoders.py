"""Spec lab-call-speed SP-5 (task 9): the video encode of the lab's clips on the GPU when the runtime has NVENC, libx264 when it does not.

The composite (1440x1280 packed colour and matte, 25 fps) is encoded with `h264_nvenc` at the same size, pixel format and packing.
Colab's T4 runtime often exposes compute only, with no NVENC library, so the lab asks once at start (one tiny test encode), logs the
answer, and uses the old libx264 command when NVENC is not there. If NVENC fails on a clip, that clip is encoded again with libx264;
after `max_failures` such clips NVENC is left off for the process. The `nvenc` flag turns it off by hand. Nothing here is torch: plain
Python, tested on the PC with a fake ffmpeg.
"""
from __future__ import annotations

import subprocess
import threading

LIBX264 = ["-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p", "-movflags", "+faststart"]


def nvenc_args(cq: int = 21) -> list[str]:
    """Constant-quality VBR (lower cq = more bits). yuv420p and +faststart as with libx264; if the transparent edges show fringing,
    lower LAB_NVENC_CQ (the chroma is subsampled the same in both encoders, so more bits is the only lever)."""
    return ["-c:v", "h264_nvenc", "-preset", "p4", "-rc", "vbr", "-cq", str(cq), "-b:v", "0", "-pix_fmt", "yuv420p", "-movflags", "+faststart"]


def mux_args(copy: bool) -> list[str]:
    """Adds the voice to MuseTalk's silent frames. The compositor decodes this file and encodes the final clip, so the picture need not
    be encoded a second time here: `copy` keeps MuseTalk's own frames as they are (and spares one lossy generation)."""
    return ["-c:v", "copy", "-c:a", "aac", "-shortest"] if copy else ["-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest"]


def run_command(cmd: list[str]) -> tuple[int, str]:
    r = subprocess.run(cmd, capture_output=True, text=True, timeout=30)
    return r.returncode, r.stderr


def probe_nvenc(run=run_command) -> tuple[bool, str]:
    """(available, reason): one 0.1 s test encode with h264_nvenc, nothing written."""
    cmd = ["ffmpeg", "-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i", "color=c=black:s=256x256:d=0.1:r=10",
           "-frames:v", "1", "-c:v", "h264_nvenc", "-f", "null", "-"]
    try:
        code, err = run(cmd)
    except Exception as e:      # noqa: BLE001 - no ffmpeg, a timeout: not available
        return False, type(e).__name__
    if code == 0:
        return True, "ok"
    first = next((ln.strip() for ln in (err or "").splitlines() if ln.strip()), "ffmpeg failed")
    return False, first[:160]


class Encoder:
    def __init__(self, run=run_command, enabled=lambda: True, cq: int = 21, max_failures: int = 3):
        self._run, self.enabled, self.cq, self.max_failures = run, enabled, cq, max_failures
        self._lock = threading.Lock()
        self._probed = False
        self.available, self.reason = False, "not probed"
        self.failures = 0
        self.used = {"h264_nvenc": 0, "libx264": 0}

    def probe(self) -> str:
        """Asks ffmpeg once per process and logs the answer; later calls only return it."""
        with self._lock:
            if not self._probed:
                self.available, self.reason = probe_nvenc(self._run)
                self._probed = True
                print(f"[encoder] {self.describe()}", flush=True)
        return self.describe()

    def describe(self) -> str:
        return "h264_nvenc" if self.available else f"libx264 (nvenc not available: {self.reason})"

    def current(self) -> str:
        self.probe()
        return "h264_nvenc" if (self.enabled() and self.available and self.failures < self.max_failures) else "libx264"

    def args(self, name: str) -> list[str]:
        return nvenc_args(self.cq) if name == "h264_nvenc" else list(LIBX264)

    def run(self, encode):
        """encode(name, video_args) does one whole encode and returns its result. NVENC first when it is there and on; an error in it means
        this clip is encoded again with libx264 (counted and logged); an error in libx264 is not hidden."""
        name = self.current()
        if name == "libx264":
            self.used["libx264"] += 1
            return encode("libx264", self.args("libx264"))
        try:
            result = encode(name, self.args(name))
            self.used[name] += 1
            return result
        except Exception as e:      # noqa: BLE001
            self.failures += 1
            tail = "; NVENC is left off now" if self.failures >= self.max_failures else ""
            print(f"[nvenc] this clip fell back to libx264: {type(e).__name__}: {str(e)[:120]} (failures {self.failures}/{self.max_failures}{tail})", flush=True)
            self.used["libx264"] += 1
            return encode("libx264", self.args("libx264"))
