"""Packed-alpha output for the lab (spec future-self-v2 FSV2-3).

The lab no longer paints a room behind the person. It cuts the person out with MediaPipe selfie
segmentation (Apache 2.0) and writes one H.264 MP4 whose frame is twice as wide as the picture: the
colour picture on the left half and the alpha matte (white = person, feathered 3 px) on the right half.
The app unpacks it in a shader and draws the person over its own backdrop and pumpkin.
Picture: 720 x 1280. Packed frame: 1440 x 1280.
"""
from __future__ import annotations

import subprocess
from pathlib import Path

import cv2
import numpy as np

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
    """(x, y, w, h) of the person's frame on the 720 x 1280 picture."""
    pw, ph = person_size
    w = int(W * PERSON_WIDTH)
    h = int(round(ph * w / pw))
    x = (W - w) // 2
    y = int(H * PERSON_CENTRE_Y - h / 2)
    return x, y, w, h


def feather(mask: np.ndarray, px: int = FEATHER_PX) -> np.ndarray:
    """Softens the matte edge, keeps it within 0..1."""
    return np.clip(cv2.GaussianBlur(mask.astype(np.float32), (0, 0), px), 0.0, 1.0)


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
        self.seg = ImageSegmenter.create_from_options(ImageSegmenterOptions(
            base_options=BaseOptions(model_asset_path=str(segmenter_model)),
            running_mode=RunningMode.IMAGE, output_confidence_masks=True, output_category_mask=False,
        ))

    def mask(self, bgr: np.ndarray) -> np.ndarray:
        img = self.mp.Image(image_format=self.mp.ImageFormat.SRGB, data=cv2.cvtColor(bgr, cv2.COLOR_BGR2RGB))
        res = self.seg.segment(img)
        return res.confidence_masks[0].numpy_view().astype(np.float32)

    def composite(self, person: Path, audio: Path | None, out: Path) -> Path:
        cap = cv2.VideoCapture(str(person))
        cmd = ["ffmpeg", "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "bgr24", "-s", f"{PACKED_W}x{PACKED_H}", "-r", str(FPS), "-i", "-"]
        if audio is not None:
            cmd += ["-i", str(audio), "-c:a", "aac", "-shortest"]
        cmd += ["-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p", "-movflags", "+faststart", str(out)]
        enc = subprocess.Popen(cmd, stdin=subprocess.PIPE)
        while True:
            ok, f = cap.read()
            if not ok:
                break
            enc.stdin.write(pack_frame(f, self.mask(f)).tobytes())
        cap.release()
        enc.stdin.close()
        enc.wait()
        return out
