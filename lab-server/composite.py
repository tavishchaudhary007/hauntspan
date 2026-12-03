"""Packed-alpha output for the lab (spec future-self-v2 FSV2-3).

The lab no longer paints a room behind the person. It cuts the person out with MediaPipe selfie
segmentation (Apache 2.0) and writes one H.264 MP4 whose frame is twice as wide as the picture: the
colour picture on the left half and the alpha matte (white = person, feathered 3 px) on the right half.
The app unpacks it in a shader and draws the person over its own backdrop and pumpkin.
Picture: 720 x 1280. Packed frame: 1440 x 1280.
"""
from __future__ import annotations

import os
import subprocess
import threading
from pathlib import Path

import cv2
import numpy as np

import encoders
import flags
import framepipe
import timing

W, H = 720, 1280
PACKED_W, PACKED_H = 2 * W, H
FPS = 25
# Where the person goes in the picture: centred, head and shoulders in the middle third.
PERSON_WIDTH = 0.80          # share of the frame width the person's frame spans
PERSON_CENTRE_Y = 0.53       # vertical centre of the person's frame, as a share of the height
FEATHER_PX = 3               # matte edge softness (Gaussian sigma, px)


def packed_size() -> tuple[int, int]:
    """(width, height) of the packed-alpha frame."""
    return PACKED_W, PACKED_H


def place(person_size: tuple[int, int]) -> tuple[int, int, int, int]:
    """(x, y, w, h) of the person's frame on the 720 x 1280 picture (spec real-call-fixes RC-2): the whole frame
    fits (never cropped), centred sideways, and its bottom edge sits on the picture's bottom edge, so a photo that
    ends at the chest or waist reads as normal video-call framing instead of a body cut off in mid-air."""
    pw, ph = person_size
    s = min(W * PERSON_WIDTH / pw, H / ph)
    w = int(round(pw * s)); h = int(round(ph * s))
    x = (W - w) // 2
    y = H - h
    return x, y, w, h


def feather(mask: np.ndarray, px: int = FEATHER_PX) -> np.ndarray:
    """Softens the matte edge, keeps it within 0..1."""
    return np.clip(cv2.GaussianBlur(mask.astype(np.float32), (0, 0), px), 0.0, 1.0)


def stretch_bottom(img: np.ndarray, amount: float) -> np.ndarray:
    """Breathing (spec real-call-realism RR-2.1): stretches [img] vertically by (1 + amount) about its bottom row, which
    stays where it is, so the shoulders and chest rise and the lower edge does not move."""
    if amount <= 0:
        return img
    h, w = img.shape[:2]
    k = 1.0 + amount
    m = np.array([[1.0, 0.0, 0.0], [0.0, k, (h - 1) * (1.0 - k)]], np.float32)
    return cv2.warpAffine(img, m, (w, h), flags=cv2.INTER_LINEAR, borderMode=cv2.BORDER_REPLICATE)


def pack_frame(frame: np.ndarray, mask: np.ndarray) -> np.ndarray:
    """One packed frame (BGR, 1440 x 1280): colour left, matte right. Outside the person the matte is 0
    and the colour is black, so nothing of the old background is kept."""
    x, y, w, h = place((frame.shape[1], frame.shape[0]))
    fr = cv2.resize(frame, (w, h), interpolation=cv2.INTER_AREA)
    m = feather(cv2.resize(mask.astype(np.float32), (w, h)))
    colour = np.zeros((H, W, 3), np.uint8)
    matte = np.zeros((H, W), np.float32)
    x0, y0, x1, y1 = max(x, 0), max(y, 0), min(x + w, W), min(y + h, H)
    colour[y0:y1, x0:x1] = fr[y0 - y:y1 - y, x0 - x:x1 - x]
    matte[y0:y1, x0:x1] = m[y0 - y:y1 - y, x0 - x:x1 - x]
    # Colour stays straight (not premultiplied): the app's shader multiplies it by the matte once.
    matte_bgr = np.repeat((matte * 255).astype(np.uint8)[..., None], 3, axis=2)
    return np.concatenate([colour, matte_bgr], axis=1)


GPU_PACK_BATCH = 25


def _gauss_kernel(sigma: float = FEATHER_PX) -> np.ndarray:
    """The kernel cv2.GaussianBlur((0, 0), sigma) uses on this float32 matte: size round(sigma * 4 * 2 + 1) made odd (25 for sigma 3; checked
    against OpenCV in tests/test_frame_queue.py)."""
    k = int(round(sigma * 4 * 2 + 1)) | 1
    return cv2.getGaussianKernel(k, sigma, cv2.CV_32F).ravel()


def pack_frames_gpu(frames: list, mattes: list, torch, device="cuda") -> list:
    """Task 16: the same packed frames as pack_frame, for a batch, with the resize, the matte blur and the packing done on the GPU.
    frames: BGR uint8 pictures of one size; mattes: float32 0..1 of the same size. Returns packed BGR uint8 frames (1440 x 1280).
    The colour resize uses area averaging (OpenCV's INTER_AREA with whole-pixel weights); the matte resize is bilinear and the
    blur is the same Gaussian with mirrored borders, so the result differs from pack_frame only by rounding at some edge pixels
    (measured by the pack self-check)."""
    import torch.nn.functional as F
    n = len(frames)
    h0, w0 = frames[0].shape[:2]
    x, y, w, h = place((w0, h0))
    with torch.no_grad():
        f = torch.from_numpy(np.stack(frames)).to(device).permute(0, 3, 1, 2).float()
        fr = F.interpolate(f, size=(h, w), mode="area").round().clamp(0, 255)
        m = torch.from_numpy(np.stack([np.asarray(mm, np.float32) for mm in mattes]))[:, None].to(device)
        m = F.interpolate(m, size=(h, w), mode="bilinear", align_corners=False)
        k = torch.from_numpy(_gauss_kernel()).to(device)
        r = k.numel() // 2
        m = F.conv2d(F.pad(m, (r, r, 0, 0), mode="reflect"), k.view(1, 1, 1, -1))
        m = F.conv2d(F.pad(m, (0, 0, r, r), mode="reflect"), k.view(1, 1, -1, 1)).clamp(0, 1)
        colour = torch.zeros((n, 3, H, W), device=device)
        matte = torch.zeros((n, 1, H, W), device=device)
        x0, y0, x1, y1 = max(x, 0), max(y, 0), min(x + w, W), min(y + h, H)
        colour[:, :, y0:y1, x0:x1] = fr[:, :, y0 - y:y1 - y, x0 - x:x1 - x]
        matte[:, :, y0:y1, x0:x1] = m[:, :, y0 - y:y1 - y, x0 - x:x1 - x]
        matte8 = (matte * 255).floor().repeat(1, 3, 1, 1)
        packed = torch.cat([colour, matte8], dim=3).to(torch.uint8).permute(0, 2, 3, 1).contiguous().cpu().numpy()
    return list(packed)


class Compositor:
    _local = threading.local()          # per thread: no GPU waits in the overlap thread
    _mattes: dict = {}
    _mattes_lock = threading.Lock()
    def __init__(self, segmenter_model: Path):
        import mediapipe as mp
        from mediapipe.tasks.python import BaseOptions
        from mediapipe.tasks.python.vision import ImageSegmenter, ImageSegmenterOptions, RunningMode

        self.mp = mp
        self._mattes = {}                   # per compositor (the class attribute is only a default)
        self.encoder = encoders.Encoder(enabled=lambda: flags.get("nvenc"), cq=int(os.environ.get("LAB_NVENC_CQ", "21")))
        self.seg = ImageSegmenter.create_from_options(ImageSegmenterOptions(
            base_options=BaseOptions(model_asset_path=str(segmenter_model)),
            running_mode=RunningMode.IMAGE, output_confidence_masks=True, output_category_mask=False,
        ))

    def mask(self, bgr: np.ndarray) -> np.ndarray:
        with self._st("comp.segment"):
            img = self.mp.Image(image_format=self.mp.ImageFormat.SRGB, data=cv2.cvtColor(bgr, cv2.COLOR_BGR2RGB))
            res = self.seg.segment(img)
            return res.confidence_masks[0].numpy_view().astype(np.float32)

    def composite(self, person: Path, audio: Path | None, out: Path, breath=None) -> Path:
        """[breath]: optional per-frame stretch amounts (life.Track.breath); the last value is held past its end."""
        # The final encode: NVENC when the runtime has it and the flag is on, else the libx264 command as before (spec lab-call-speed SP-5).
        self.encoder.run(lambda name, vargs: self._encode(person, audio, out, breath, vargs))
        if audio is not None:
            with timing.stage("comp.audio"):
                ensure_audio(out, audio)
        return out

    # ------------------------------------------------------------------ tasks 16-18: mattes cache, frames in memory, overlap

    def _st(self, name: str):
        """A stage; in the overlap thread no GPU wait (a device-wide wait there would stall on, and distort, the lip sync's work)."""
        return timing.stage(name, sync=not getattr(self._local, "nosync", False))

    def loop_mattes(self, base: Path) -> list:
        """Task 16: the matte of every frame of the idle loop [base], made once (flag matte_cache) and kept as 8 bit (about 0.3 MB a
        frame at the lab's picture size). Keyed by the file's path, time and size, like the avatars; dropped by forget_mattes."""
        st = Path(base).stat()
        key = f"{base}|{st.st_mtime_ns}|{st.st_size}"
        with self._mattes_lock:
            got = self._mattes.get(key)
        if got is not None:
            return got
        cap = cv2.VideoCapture(str(base))
        out = []
        try:
            while True:
                ok, f = cap.read()
                if not ok:
                    break
                out.append(np.round(self.mask(f) * 255).astype(np.uint8))
        finally:
            cap.release()
        with self._mattes_lock:
            self._mattes[key] = out
        return out

    def forget_mattes(self, root: str) -> int:
        with self._mattes_lock:
            gone = [k for k in self._mattes if k.startswith(str(root))]
            for k in gone:
                del self._mattes[k]
        return len(gone)

    def composite_frames(self, frames, audio: Path | None, out: Path, breath=None, overlap: bool = False, matte_of=None, check=None) -> Path:
        """Tasks 17 and 18: the lip-synced [frames] (an iterator of BGR pictures, in order) straight into the packed-alpha encode, with no
        intermediate video. [overlap]: the encode runs in its own thread while the next frames are made (bounded queue); never two lip
        syncs. [matte_of](i): the cached matte (float32 0..1) of frame i, or None to segment the frame as before. [check]: raises to cancel.
        With NVENC (which may need a second try with libx264) the frames are kept first, so nothing is lost on a retry."""
        if self.encoder.current() == "h264_nvenc":
            kept = []
            for f in frames:
                if check is not None:
                    check()
                kept.append(f)
            self.encoder.run(lambda name, vargs: self._encode_frames(iter(kept), audio, out, breath, vargs, matte_of))
        else:
            self.encoder.used["libx264"] += 1
            vargs = self.encoder.args("libx264")
            if overlap:
                framepipe.run_overlapped(frames, lambda it: self._encode_frames(it, audio, out, breath, vargs, matte_of, nosync=True), 8, check)
            else:
                framepipe.run_sequential(frames, lambda it: self._encode_frames(it, audio, out, breath, vargs, matte_of), check)
        if audio is not None:
            with timing.stage("comp.audio"):
                ensure_audio(out, audio)
        return out

    def _encode(self, person: Path, audio: Path | None, out: Path, breath, vargs: list) -> None:
        """One whole encode of [person] into [out] with the video arguments [vargs]; raises when ffmpeg fails, so the caller can retry."""
        cap = cv2.VideoCapture(str(person))

        def frames():
            while True:
                with timing.stage("comp.read"):
                    ok, f = cap.read()
                if not ok:
                    return
                yield f

        try:
            self._encode_frames(frames(), audio, out, breath, vargs, None)
        finally:
            cap.release()

    def _encode_frames(self, frames, audio: Path | None, out: Path, breath, vargs: list, matte_of, nosync: bool = False) -> None:
        """The packed-alpha encode of an iterator of frames; the old per-frame code, with the optional cached matte and GPU pack."""
        self._local.nosync = nosync
        cmd = ["ffmpeg", "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "bgr24", "-s", f"{PACKED_W}x{PACKED_H}", "-r", str(FPS), "-i", "-"]
        if audio is not None:
            cmd += ["-i", str(audio), "-c:a", "aac", "-shortest"]
        cmd += vargs + [str(out)]
        enc = subprocess.Popen(cmd, stdin=subprocess.PIPE, stderr=subprocess.PIPE)
        use_gpu = flags.get("gpu_pack") and not nosync_gpu_off(self)
        pending: list = []          # (frame, matte) waiting for a GPU batch

        def write(packed: np.ndarray) -> None:
            with self._st("comp.encode"):
                enc.stdin.write(packed.tobytes())

        def flush() -> None:
            if not pending:
                return
            fs, ms = zip(*pending)
            pending.clear()
            try:
                with self._st("comp.pack"):
                    done = pack_frames_gpu(list(fs), list(ms), self._torch())
            except Exception as e:      # noqa: BLE001 - the CPU pack below, for this batch
                if not getattr(self, "_gpu_pack_warned", False):
                    self._gpu_pack_warned = True
                    print(f"[gpu-pack] fell back to the CPU pack: {type(e).__name__}: {str(e)[:120]}", flush=True)
                with self._st("comp.pack"):
                    done = [pack_frame(f, m) for f, m in zip(fs, ms)]
            for p in done:
                write(p)

        try:
            i = 0
            for f in frames:
                cached = matte_of(i) if matte_of is not None else None
                m = cached if cached is not None else self.mask(f)
                with self._st("comp.pack"):
                    if breath is not None and len(breath):
                        b = float(breath[min(i, len(breath) - 1)])
                        f, m = stretch_bottom(f, b), stretch_bottom(m, b)
                    if use_gpu:
                        pending.append((f, m))
                        packed = None
                    else:
                        packed = pack_frame(f, m)
                if packed is not None:
                    write(packed)
                elif len(pending) >= GPU_PACK_BATCH:
                    flush()
                i += 1
            flush()
            with self._st("comp.encode"):
                enc.stdin.close()
                err = enc.stderr.read().decode(errors="replace") if enc.stderr is not None else ""
                code = enc.wait()
            if code != 0:
                first = next((ln.strip() for ln in err.splitlines() if ln.strip()), "no message")
                raise RuntimeError(f"ffmpeg exit {code}: {first[:160]}")
        except BaseException:
            enc.kill()
            raise
        finally:
            self._local.nosync = False

    @staticmethod
    def _torch():
        import torch
        return torch


def nosync_gpu_off(comp) -> bool:
    """The GPU pack needs CUDA; without it (a PC, a CPU runtime) the flag is ignored."""
    try:
        import torch
        return not torch.cuda.is_available()
    except Exception:      # noqa: BLE001
        return True


def has_audio(video: Path) -> bool:
    """True when [video] has an audio stream (ffprobe)."""
    r = subprocess.run(["ffprobe", "-v", "error", "-select_streams", "a", "-show_entries", "stream=index", "-of", "csv=p=0", str(video)],
                       capture_output=True, text=True)
    return r.returncode == 0 and r.stdout.strip() != ""


def ensure_audio(video: Path, audio: Path) -> None:
    """Spec real-call-fixes RC-1.1: a spoken clip must carry its voice. When the encode dropped it, mux the WAV
    back in (video copied, AAC audio, -shortest keeps them in step) and say so loudly in the log."""
    if has_audio(video):
        return
    print(f"[audio] {video.name} had no audio stream: muxing {audio.name} back in", flush=True)
    fixed = video.with_name(video.stem + ".withaudio.mp4")
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", str(video), "-i", str(audio), "-map", "0:v:0", "-map", "1:a:0",
                    "-c:v", "copy", "-c:a", "aac", "-shortest", "-movflags", "+faststart", str(fixed)], check=True)
    fixed.replace(video)
    if not has_audio(video):
        raise RuntimeError(f"{video.name} still has no audio after the remux")
