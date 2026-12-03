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
from pathlib import Path

import cv2
import numpy as np

import encoders
import flags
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


class Compositor:
    def __init__(self, segmenter_model: Path):
        import mediapipe as mp
        from mediapipe.tasks.python import BaseOptions
        from mediapipe.tasks.python.vision import ImageSegmenter, ImageSegmenterOptions, RunningMode

        self.mp = mp
        self.encoder = encoders.Encoder(enabled=lambda: flags.get("nvenc"), cq=int(os.environ.get("LAB_NVENC_CQ", "21")))
        self.seg = ImageSegmenter.create_from_options(ImageSegmenterOptions(
            base_options=BaseOptions(model_asset_path=str(segmenter_model)),
            running_mode=RunningMode.IMAGE, output_confidence_masks=True, output_category_mask=False,
        ))

    def mask(self, bgr: np.ndarray) -> np.ndarray:
        with timing.stage("comp.segment"):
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

    def _encode(self, person: Path, audio: Path | None, out: Path, breath, vargs: list) -> None:
        """One whole encode of [person] into [out] with the video arguments [vargs]; raises when ffmpeg fails, so the caller can retry."""
        cap = cv2.VideoCapture(str(person))
        cmd = ["ffmpeg", "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "bgr24", "-s", f"{PACKED_W}x{PACKED_H}", "-r", str(FPS), "-i", "-"]
        if audio is not None:
            cmd += ["-i", str(audio), "-c:a", "aac", "-shortest"]
        cmd += vargs + [str(out)]
        enc = subprocess.Popen(cmd, stdin=subprocess.PIPE, stderr=subprocess.PIPE)
        try:
            i = 0
            while True:
                with timing.stage("comp.read"):
                    ok, f = cap.read()
                if not ok:
                    break
                m = self.mask(f)
                with timing.stage("comp.pack"):
                    if breath is not None and len(breath):
                        b = float(breath[min(i, len(breath) - 1)])
                        f, m = stretch_bottom(f, b), stretch_bottom(m, b)
                    packed = pack_frame(f, m).tobytes()
                with timing.stage("comp.encode"):
                    enc.stdin.write(packed)
                i += 1
            with timing.stage("comp.encode"):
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
            cap.release()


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
