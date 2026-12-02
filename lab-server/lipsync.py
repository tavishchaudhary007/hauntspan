"""Lip sync for the lab (spec future-self-realistic FR-A.3): MuseTalk v1.5 (TMElyralab, MIT code)
@ 2536eaf, kept loaded in FP16. Follows MuseTalk's own scripts/realtime_inference.py: each idle loop is
prepared once (face boxes, latents, blend masks), then every sentence only runs the audio through
whisper and the UNet, starting at the given point of the loop.
"""
from __future__ import annotations

import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path

import cv2
import numpy as np

import timing

FPS = 25

# Mouth-only blending (FSV2-4.3): MuseTalk's defaults are 90 px cheeks and the top at 0.5 of the face box.
MOUTH_CHEEK_WIDTH = 50
MOUTH_UPPER_BOUNDARY = 0.62


@dataclass
class Avatar:
    frames: list
    coords: list
    latents: list
    masks: list
    mask_boxes: list


def face_box(points: np.ndarray, h: int) -> list[int]:
    """MuseTalk's face box from MediaPipe points, the same rule as its get_landmark_and_bbox: the
    landmarks' left, right and bottom, and a top as far above the nose bridge as the chin is below it."""
    x1, x2 = points[:, 0].min(), points[:, 0].max()
    y2 = points[:, 1].max()
    mid = points[195, 1]            # nose bridge, dlib point 29
    y1 = max(0.0, mid - (y2 - mid))
    return [int(x1), int(y1), int(x2), int(min(y2, h))]


class LipSyncer:
    def __init__(self, musetalk_dir: Path, face_landmarker: Path, batch_size: int = 16):
        import os
        sys.path.insert(0, str(musetalk_dir))
        import mediapipe as mp
        import torch
        from mediapipe.tasks.python import BaseOptions
        from mediapipe.tasks.python.vision import FaceLandmarker, FaceLandmarkerOptions, RunningMode
        from transformers import WhisperModel
        from musetalk.utils.audio_processor import AudioProcessor          # noqa: E402  (MuseTalk's own code)
        from musetalk.utils.blending import get_image_blending, get_image_prepare_material  # noqa: E402
        from musetalk.utils.face_parsing import FaceParsing                # noqa: E402
        from musetalk.utils.utils import datagen, load_all_model           # noqa: E402

        # MuseTalk's VAE and face parser load from ./models/..., so load from its folder.
        prev = os.getcwd()
        os.chdir(str(musetalk_dir))
        try:
            d = Path("models")
            self.mp = mp
            self.landmarker = FaceLandmarker.create_from_options(FaceLandmarkerOptions(
                base_options=BaseOptions(model_asset_path=str(face_landmarker)), running_mode=RunningMode.IMAGE, num_faces=1))
            self.torch, self.datagen = torch, datagen
            self.prepare_material, self.blend = get_image_prepare_material, get_image_blending
            self.device = torch.device("cuda")
            self.vae, self.unet, self.pe = load_all_model(
                unet_model_path=str(d / "musetalkV15" / "unet.pth"), vae_type="sd-vae",
                unet_config=str(d / "musetalkV15" / "musetalk.json"), device=self.device,
            )
            self._init_rest(d, AudioProcessor, WhisperModel, FaceParsing, batch_size)
        finally:
            os.chdir(prev)

    def _init_rest(self, d, AudioProcessor, WhisperModel, FaceParsing, batch_size):
        torch = self.torch
        self.pe = self.pe.half().to(self.device)
        self.vae.vae = self.vae.vae.half().to(self.device)
        self.unet.model = self.unet.model.half().to(self.device)
        self.timesteps = torch.tensor([0], device=self.device)
        self.audio = AudioProcessor(feature_extractor_path=str(d / "whisper"))
        self.whisper = WhisperModel.from_pretrained(str(d / "whisper")).to(device=self.device, dtype=self.unet.model.dtype).eval()
        self.whisper.requires_grad_(False)
        # Narrow cheeks and a lower top edge: MuseTalk edits only the mouth region (FSV2-4.3).
        self.fp = FaceParsing(left_cheek_width=MOUTH_CHEEK_WIDTH, right_cheek_width=MOUTH_CHEEK_WIDTH)
        self.batch = batch_size
        self.avatars: dict[str, Avatar] = {}

    def _avatar(self, base: Path) -> Avatar:
        key = str(base)
        if key in self.avatars:
            return self.avatars[key]
        cap = cv2.VideoCapture(str(base))
        frames = []
        with timing.stage("mt.read"):
            while True:
                ok, f = cap.read()
                if not ok:
                    break
                frames.append(f)
        cap.release()
        coords = []
        last = None
        for f in frames:
            with timing.stage("mt.detect"):
                res = self.landmarker.detect(self.mp.Image(image_format=self.mp.ImageFormat.SRGB, data=np.ascontiguousarray(cv2.cvtColor(f, cv2.COLOR_BGR2RGB))))
                if res.face_landmarks:
                    h, w = f.shape[:2]
                    pts = np.array([[p.x * w, p.y * h] for p in res.face_landmarks[0]], np.float32)
                    last = face_box(pts, h)
            if last is None:
                raise ValueError("no face in the idle loop")
            coords.append(list(last))
        latents, masks, boxes = [], [], []
        for i, (box, frame) in enumerate(zip(coords, frames)):
            x1, y1, x2, y2 = box
            y2 = min(y2 + 10, frame.shape[0])               # v1.5 extra margin
            coords[i] = [x1, y1, x2, y2]
            crop = cv2.resize(frame[y1:y2, x1:x2], (256, 256), interpolation=cv2.INTER_LANCZOS4)
            with timing.stage("mt.vae_encode"):
                latents.append(self.vae.get_latents_for_unet(crop))
            with timing.stage("mt.parse"):
                mask, crop_box = self.prepare_material(frame, [x1, y1, x2, y2], upper_boundary_ratio=MOUTH_UPPER_BOUNDARY, fp=self.fp, mode="jaw")
            masks.append(mask)
            boxes.append(crop_box)
        av = Avatar(frames, coords, latents, masks, boxes)
        self.avatars[key] = av
        return av

    def lipsync(self, base: Path, start_s: float, audio: Path, out: Path) -> Path:
        av = self._avatar(base)
        n = len(av.frames)
        start = int(start_s * FPS) % n
        rot = lambda xs: xs[start:] + xs[:start]   # noqa: E731
        frames, coords, latents, masks, boxes = map(rot, (av.frames, av.coords, av.latents, av.masks, av.mask_boxes))
        dtype = self.unet.model.dtype
        with timing.stage("mt.whisper"):
            feats, length = self.audio.get_audio_feature(str(audio), weight_dtype=dtype)
            chunks = self.audio.get_whisper_chunk(feats, self.device, dtype, self.whisper, length, fps=FPS,
                                                  audio_padding_length_left=2, audio_padding_length_right=2)
        h, w = frames[0].shape[:2]
        silent = out.with_name(out.stem + "_v.mp4")
        writer = cv2.VideoWriter(str(silent), cv2.VideoWriter_fourcc(*"mp4v"), FPS, (w, h))
        idx = 0
        with self.torch.no_grad():
            for wb, lb in self.datagen(chunks, latents, self.batch):
                with timing.stage("mt.unet"):
                    feat = self.pe(wb.to(self.device))
                    pred = self.unet.model(lb.to(device=self.device, dtype=dtype), self.timesteps, encoder_hidden_states=feat).sample
                with timing.stage("mt.vae_decode"):
                    decoded = list(self.vae.decode_latents(pred.to(dtype=self.vae.vae.dtype)))
                for res in decoded:
                    with timing.stage("mt.blend"):
                        i = idx % n
                        x1, y1, x2, y2 = coords[i]
                        face = cv2.resize(res.astype(np.uint8), (x2 - x1, y2 - y1))
                        writer.write(self.blend(frames[i].copy(), face, coords[i], masks[i], boxes[i]))
                    timing.mark("first_frame")           # the first lip-synced frame exists
                    idx += 1
        writer.release()
        with timing.stage("mt.mux"):
            subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", str(silent), "-i", str(audio), "-c:v", "libx264",
                            "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", str(out)], check=True)
        silent.unlink(missing_ok=True)
        return out
