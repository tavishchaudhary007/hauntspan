"""Face aging for the lab (spec future-self-realistic FR-A.3).

Default: SAM ("Only a Matter of Style", MIT code, yuval-alaluf/SAM @ c1895ae). Opt-in: FADING
(MunchkinChen/FADING @ 14fefbf), which has no licence file, so the notebook only uses it when the user
sets USE_FADING=1 themselves. See third_party/NOTICE.md.

Alignment uses MediaPipe's face points (Apache 2.0) for the FFHQ quad, in place of dlib.

Identity: the model only re-renders the FFHQ-aligned face crop of the user's own photo, and the result
is pasted back with a feathered mask onto the original photo, so clothes, shoulders and background are
the user's real ones. If no face is found the photo is refused; a different face is never invented.
"""
from __future__ import annotations

import subprocess
import sys
from argparse import Namespace
from pathlib import Path

import cv2
import numpy as np

ALIGN_SIZE = 1024


# MediaPipe face mesh points standing in for dlib's 68: the eye on the image's left (the person's
# right eye, dlib 36-41), the other eye (dlib 42-47) and the mouth corners (dlib 48 and 54).
MP_EYE_LEFT = [33, 160, 158, 133, 153, 144]
MP_EYE_RIGHT = [362, 385, 387, 263, 373, 380]
MP_MOUTH_LEFT, MP_MOUTH_RIGHT = 61, 291


def ffhq_quad_points(eye_left: np.ndarray, eye_right: np.ndarray, mouth_left: np.ndarray, mouth_right: np.ndarray) -> np.ndarray:
    """The FFHQ alignment quad (4 x 2, clockwise from top-left) from eye centres and mouth corners."""
    eye_avg = (eye_left + eye_right) * 0.5
    eye_to_eye = eye_right - eye_left
    mouth_avg = (mouth_left + mouth_right) * 0.5
    eye_to_mouth = mouth_avg - eye_avg
    x = eye_to_eye - np.flipud(eye_to_mouth) * [-1, 1]
    x /= np.hypot(*x)
    x *= max(np.hypot(*eye_to_eye) * 2.0, np.hypot(*eye_to_mouth) * 1.8)
    y = np.flipud(x) * [-1, 1]
    c = eye_avg + eye_to_mouth * 0.1
    return np.stack([c - x - y, c - x + y, c + x + y, c + x - y]).astype(np.float32)


def ffhq_quad(mp_landmarks: np.ndarray) -> np.ndarray:
    """The FFHQ quad from MediaPipe's 478 face points (pixels, N x 2)."""
    lm = mp_landmarks
    return ffhq_quad_points(lm[MP_EYE_LEFT].mean(0), lm[MP_EYE_RIGHT].mean(0), lm[MP_MOUTH_LEFT], lm[MP_MOUTH_RIGHT])


def align_matrix(quad: np.ndarray, size: int = ALIGN_SIZE) -> np.ndarray:
    """Perspective matrix from the photo to the aligned square (the quad's corners -> square corners)."""
    dst = np.float32([[0, 0], [0, size], [size, size], [size, 0]])
    return cv2.getPerspectiveTransform(quad, dst)


def paste_back(photo: np.ndarray, aged_crop: np.ndarray, m: np.ndarray) -> np.ndarray:
    """Warps the aged aligned crop back into the photo and blends it with a feathered oval."""
    h, w = photo.shape[:2]
    size = aged_crop.shape[0]
    inv = np.linalg.inv(m)
    back = cv2.warpPerspective(aged_crop, inv, (w, h), flags=cv2.INTER_LANCZOS4, borderMode=cv2.BORDER_REFLECT)
    mask = np.zeros((size, size), np.float32)
    cv2.ellipse(mask, (size // 2, int(size * 0.52)), (int(size * 0.40), int(size * 0.47)), 0, 0, 360, 1.0, -1)
    mask = cv2.GaussianBlur(mask, (0, 0), size * 0.04)
    mask = cv2.warpPerspective(mask, inv, (w, h))[..., None]
    return (back.astype(np.float32) * mask + photo.astype(np.float32) * (1 - mask)).clip(0, 255).astype(np.uint8)


class Ager:
    """Ages the user's own face to a target age. Loaded once and kept on the GPU."""

    def __init__(self, sam_dir: Path, sam_ckpt: Path, face_landmarker: Path, fading_dir: Path | None = None, fading_ckpt: Path | None = None):
        import mediapipe as mp
        import torch
        from mediapipe.tasks.python import BaseOptions
        from mediapipe.tasks.python.vision import FaceLandmarker, FaceLandmarkerOptions, RunningMode
        from torchvision import transforms

        self.torch, self.mp = torch, mp
        self.landmarker = FaceLandmarker.create_from_options(FaceLandmarkerOptions(
            base_options=BaseOptions(model_asset_path=str(face_landmarker)), running_mode=RunningMode.IMAGE, num_faces=2))
        self.fading_dir, self.fading_ckpt = fading_dir, fading_ckpt
        sys.path.insert(0, str(sam_dir))
        from datasets.augmentations import AgeTransformer   # noqa: E402  (SAM's own code)
        from models.psp import pSp                          # noqa: E402
        from utils.common import tensor2im                  # noqa: E402

        ckpt = torch.load(str(sam_ckpt), map_location="cpu")
        opts = ckpt["opts"]
        opts["checkpoint_path"] = str(sam_ckpt)
        self.net = pSp(Namespace(**opts)).eval().cuda()     # StyleGAN fused ops: kept in FP32 for stability
        self.AgeTransformer, self.tensor2im = AgeTransformer, tensor2im
        self.tf = transforms.Compose([transforms.Resize((256, 256)), transforms.ToTensor(), transforms.Normalize([0.5] * 3, [0.5] * 3)])

    def landmarks(self, rgb: np.ndarray) -> np.ndarray:
        res = self.landmarker.detect(self.mp.Image(image_format=self.mp.ImageFormat.SRGB, data=np.ascontiguousarray(rgb)))
        if len(res.face_landmarks) != 1:
            raise ValueError("need exactly one face")
        h, w = rgb.shape[:2]
        return np.array([[p.x * w, p.y * h] for p in res.face_landmarks[0]], np.float32)

    def _sam(self, crop_rgb: np.ndarray, target: float) -> np.ndarray:
        from PIL import Image
        x = self.tf(Image.fromarray(crop_rgb))
        x = self.AgeTransformer(target_age=int(round(target)))(x).unsqueeze(0).cuda().float()
        with self.torch.no_grad():
            y = self.net(x, randomize_noise=False, resize=False)[0]
        out = np.array(self.tensor2im(y).convert("RGB"))
        return cv2.resize(out, (ALIGN_SIZE, ALIGN_SIZE), interpolation=cv2.INTER_LANCZOS4)

    def _fading(self, crop_rgb: np.ndarray, chronological: float, target: float, work: Path) -> np.ndarray:
        work.mkdir(parents=True, exist_ok=True)
        src = work / "aligned.png"
        cv2.imwrite(str(src), cv2.cvtColor(crop_rgb, cv2.COLOR_RGB2BGR))
        subprocess.run(
            [sys.executable, "age_editing.py", "--image_path", str(src), "--age_init", str(int(chronological)),
             "--gender", "person", "--specialized_path", str(self.fading_ckpt), "--save_aged_dir", str(work),
             "--target_ages", str(int(round(target)))],
            cwd=str(self.fading_dir), check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=900,
        )
        out = next(p for p in work.glob("*.png") if p.name != "aligned.png")
        return cv2.resize(cv2.cvtColor(cv2.imread(str(out)), cv2.COLOR_BGR2RGB), (ALIGN_SIZE, ALIGN_SIZE))

    def age(self, photo: Path, chronological: float, target: float, out: Path) -> Path:
        rgb = cv2.cvtColor(cv2.imread(str(photo)), cv2.COLOR_BGR2RGB)
        m = align_matrix(ffhq_quad(self.landmarks(rgb)))
        crop = cv2.warpPerspective(rgb, m, (ALIGN_SIZE, ALIGN_SIZE), flags=cv2.INTER_LANCZOS4, borderMode=cv2.BORDER_REFLECT)
        if abs(target - chronological) < 0.5:
            aged = crop
        elif self.fading_ckpt is not None:
            aged = self._fading(crop, chronological, target, out.parent / f"fading_{out.stem}")
        else:
            aged = self._sam(crop, target)
        result = paste_back(rgb, aged, m)
        cv2.imwrite(str(out), cv2.cvtColor(result, cv2.COLOR_RGB2BGR))
        return out
