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

import encoders
import flags
import musetalk_fast as fast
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
            self._FaceLandmarker = FaceLandmarker
            self._landmarker_options = FaceLandmarkerOptions(
                base_options=BaseOptions(model_asset_path=str(face_landmarker)), running_mode=RunningMode.IMAGE, num_faces=1)
            self.landmarker = FaceLandmarker.create_from_options(self._landmarker_options)
            self._landmarkers = [self.landmarker]          # more are made on first use (spec lab-call-speed SP-4: one per detection thread)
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
        # SP-4 batch sizes and detection threads (task 5 probes the batches at warm-up; these are the starting values).
        import os
        self.vae_batch = int(os.environ.get("LAB_VAE_BATCH", "16"))
        self.parse_batch = int(os.environ.get("LAB_PARSE_BATCH", "16"))
        self._detect_threads = max(1, int(os.environ.get("LAB_DETECT_THREADS", "4")))
        self._shapes = None            # the real UNet input shapes, seen on the first line (for probe_batches)
        self.avatars: dict[str, Avatar] = {}

    # ------------------------------------------------------------------ per-line prep (spec lab-call-speed SP-4)

    def _make_landmarker(self):
        return self._FaceLandmarker.create_from_options(self._landmarker_options)

    def _detectors(self, n: int) -> list:
        """[n] detect functions, each with its own MediaPipe landmarker (made on first use); one thread uses one at a time."""
        while len(self._landmarkers) < n:
            self._landmarkers.append(self._make_landmarker())
        return [lambda f, lm=lm: self._detect_one(lm, f) for lm in self._landmarkers[:n]]

    def _detect_one(self, landmarker, f):
        res = landmarker.detect(self.mp.Image(image_format=self.mp.ImageFormat.SRGB, data=np.ascontiguousarray(cv2.cvtColor(f, cv2.COLOR_BGR2RGB))))
        if not res.face_landmarks:
            return None
        h, w = f.shape[:2]
        pts = np.array([[p.x * w, p.y * h] for p in res.face_landmarks[0]], np.float32)
        return face_box(pts, h)

    def _read(self, base: Path) -> list:
        cap = cv2.VideoCapture(str(base))
        frames = []
        with timing.stage("mt.read"):
            while True:
                ok, f = cap.read()
                if not ok:
                    break
                frames.append(f)
        cap.release()
        return frames

    def _boxes(self, frames, threads: int | None = None) -> list:
        """A face box for every frame (detection on every frame; a frame with no face keeps the last box)."""
        n = (self._detect_threads if flags.get("fast_detect") else 1) if threads is None else threads
        with timing.stage("mt.detect"):
            return fast.carry_last(fast.detect_boxes(frames, self._detectors(max(1, n))))

    @staticmethod
    def _coords(frames, boxes) -> list:
        """v1.5 adds a margin under the chin."""
        return [[x1, y1, x2, min(y2 + 10, f.shape[0])] for (x1, y1, x2, y2), f in zip(boxes, frames)]

    @staticmethod
    def _crops(frames, coords) -> list:
        return [cv2.resize(f[y1:y2, x1:x2], (256, 256), interpolation=cv2.INTER_LANCZOS4) for f, (x1, y1, x2, y2) in zip(frames, coords)]

    def _net_run(self, imgs):
        """MuseTalk's BiSeNet face parser on a batch of 512 px crops: the class map of each (what FaceParsing computes one at a time)."""
        torch = self.torch
        with torch.no_grad():
            x = torch.stack([self.fp.preprocess(im) for im in imgs]).to(self.device)
            return self.fp.net(x)[0].argmax(dim=1).to(torch.uint8).cpu().numpy()

    def _jaw_post(self, parsing):
        return fast.jaw_postprocess(parsing, self.fp.kernel, self.fp.cheek_kernel, self.fp.cheek_mask)

    def _prepare(self, frames, fast_path: bool | None = None, coords=None):
        """(coords, latents, masks, mask boxes) of [frames]. The batched path when the fast_prep flag is on; any error falls back to
        MuseTalk's own per-frame code, so a line never fails because of the optimisation."""
        coords = coords if coords is not None else self._coords(frames, self._boxes(frames))
        crops = self._crops(frames, coords)
        if flags.get("fast_prep") if fast_path is None else fast_path:
            try:
                with timing.stage("mt.vae_encode"):
                    latents = fast.latents_batched(self.vae, self.torch, crops, self.vae_batch)
                with timing.stage("mt.parse"):
                    parse = lambda larges: fast.parse_many(larges, self._net_run, self._jaw_post, self.parse_batch)   # noqa: E731
                    mats = fast.materials_batched(frames, coords, parse, MOUTH_UPPER_BOUNDARY)
                return coords, latents, [m for m, _ in mats], [b for _, b in mats]
            except Exception as e:      # noqa: BLE001
                import traceback
                traceback.print_exc()
                print(f"[fast-prep] fell back to the per-frame path: {type(e).__name__}", flush=True)
        latents, masks, boxes = [], [], []
        for crop, frame, (x1, y1, x2, y2) in zip(crops, frames, coords):
            with timing.stage("mt.vae_encode"):
                latents.append(self.vae.get_latents_for_unet(crop))
            with timing.stage("mt.parse"):
                mask, crop_box = self.prepare_material(frame, [x1, y1, x2, y2], upper_boundary_ratio=MOUTH_UPPER_BOUNDARY, fp=self.fp, mode="jaw")
            masks.append(mask)
            boxes.append(crop_box)
        return coords, latents, masks, boxes

    @staticmethod
    def _akey(base: Path) -> str:
        """An avatar belongs to one file's exact content: a different or re-made loop at the same path is a different avatar."""
        st = Path(base).stat()
        return f"{base}|{st.st_mtime_ns}|{st.st_size}"

    def _avatar(self, base: Path) -> Avatar:
        key = self._akey(base)
        if key in self.avatars:
            return self.avatars[key]
        frames = self._read(base)
        coords, latents, masks, boxes = self._prepare(frames)
        av = Avatar(frames, coords, latents, masks, boxes)
        self.avatars[key] = av
        return av

    def prepare_avatar(self, base: Path, should_yield=None, chunk: int = 25) -> str:
        """Spec lab-call-speed task 14: the same avatar _avatar makes on a first line, made ahead. Every frame is detected, parsed and
        encoded on its own (face boxes for all frames first, then the parse and VAE work in [chunk]-frame pieces, each independent
        of the others, so the result equals the one-go result). [should_yield] is asked between pieces; true stops with 'yielded'
        and keeps nothing, so a call line gets the GPU within one piece. 'cached' when it is already made."""
        key = self._akey(base)
        if key in self.avatars:
            return "cached"
        try:
            self.warm_vae()                      # task 15: autotuning before calls, never during one
        except Exception as e:      # noqa: BLE001 - only a speed-up
            print(f"[vae-fast] warm-up skipped: {type(e).__name__}", flush=True)
        frames = self._read(base)
        coords = self._coords(frames, self._boxes(frames))
        latents, masks, boxes = [], [], []
        for i in range(0, len(frames), chunk):
            if should_yield is not None and should_yield():
                return "yielded"
            if key in self.avatars:                  # a call line made it meanwhile: no second copy
                return "cached"
            _, l, m, b = self._prepare(frames[i:i + chunk], coords=coords[i:i + chunk])
            latents += l
            masks += m
            boxes += b
        self.avatars[key] = Avatar(frames, coords, latents, masks, boxes)
        return "ready"

    def forget_avatars(self, root: str) -> int:
        """Drops every avatar whose loop lives under [root] (a session folder that was closed, expired or deleted)."""
        gone = [k for k in self.avatars if k.startswith(str(root))]
        for k in gone:
            del self.avatars[k]
        return len(gone)

    def check_fast_prep(self, video: Path, n: int = 25) -> dict:
        """Spec lab-call-speed SP-4 self-check (cell 7d): the first [n] frames of [video] prepared the per-frame way and the fast way,
        with seconds per step and how far the results differ (face boxes in px, masks 0 to 255, VAE latent means)."""
        import time
        frames = self._read(video)[:n]
        res: dict = {"frames": len(frames), "detect_threads": self._detect_threads, "vae_batch": self.vae_batch, "parse_batch": self.parse_batch}
        t = time.perf_counter(); seq = fast.carry_last(fast.detect_boxes(frames, self._detectors(1)))
        res["detect_seconds_1_thread"] = round(time.perf_counter() - t, 2)
        t = time.perf_counter(); par = fast.carry_last(fast.detect_boxes(frames, self._detectors(max(1, self._detect_threads))))
        res["detect_seconds_threads"] = round(time.perf_counter() - t, 2)
        res["box_max_diff_px"] = int(max(abs(a - b) for x, y in zip(seq, par) for a, b in zip(x, y)))
        coords = self._coords(frames, par)
        crops = self._crops(frames, coords)
        torch = self.torch
        t = time.perf_counter(); slow = self._prepare(frames, fast_path=False); torch.cuda.synchronize()
        res["prep_seconds_per_frame_path"] = round(time.perf_counter() - t, 2)
        t = time.perf_counter(); quick = self._prepare(frames, fast_path=True); torch.cuda.synchronize()
        res["prep_seconds_fast_path"] = round(time.perf_counter() - t, 2)
        d = [np.abs(a.astype(np.int16) - b.astype(np.int16)) for a, b in zip(slow[2], quick[2])]
        res["mask_max_abs"] = int(max(x.max() for x in d))
        res["mask_mean_abs"] = round(float(np.mean([x.mean() for x in d])), 4)
        res["mask_boxes_equal"] = slow[3] == quick[3]
        one = fast.latent_means(self.vae, torch, crops, 1)
        many = fast.latent_means(self.vae, torch, crops, self.vae_batch)
        res["latent_mean_max_abs"] = round(float(max((a - b).abs().max().item() for a, b in zip(one, many))), 5)
        return res
    # ------------------------------------------------------------------ batch sizes (spec lab-call-speed SP-4, task 5)

    def get_batches(self) -> dict:
        return {"unet_and_decode": self.batch, "vae_encode": self.vae_batch, "face_parse": self.parse_batch}

    def set_batches(self, sizes: dict) -> dict:
        """Sets the batch sizes by hand (the benchmark cell compares them); unknown names and sizes under 1 are refused."""
        names = {"unet_and_decode": "batch", "vae_encode": "vae_batch", "face_parse": "parse_batch"}
        for k, v in sizes.items():
            if k not in names or not isinstance(v, int) or isinstance(v, bool) or v < 1:
                raise ValueError(k)
        for k, v in sizes.items():
            setattr(self, names[k], v)
        return self.get_batches()

    @staticmethod
    def _oom(e: BaseException) -> bool:
        return type(e).__name__ == "OutOfMemoryError"

    def _unet_decode(self, wb, lb, dtype) -> list:
        """The UNet and the VAE decode on one batch (or a half of it): the frames, as MuseTalk computes them."""
        with timing.stage("mt.unet"):
            feat = self.pe(wb.to(self.device))
            pred = self.unet.model(lb.to(device=self.device, dtype=dtype), self.timesteps, encoder_hidden_states=feat).sample
        if flags.get("vae_fast"):
            try:
                return self._vae_decode_split(pred)
            except Exception as e:      # noqa: BLE001 - MuseTalk's own decode below
                if not getattr(self, "_vae_fast_warned", False):
                    self._vae_fast_warned = True
                    print(f"[vae-fast] fell back to MuseTalk's decode: {type(e).__name__}: {str(e)[:120]}", flush=True)
        with timing.stage("mt.vae_decode"):
            return list(self.vae.decode_latents(pred.to(dtype=self.vae.vae.dtype)))

    # ------------------------------------------------------------------ task 15: the VAE decode, split into decode and copy

    def vae_opts(self) -> set:
        """LAB_VAE_OPTS (a comma list of channels_last, cudnn, pinned), or the set a check put in self._vae_opts."""
        import os
        if getattr(self, "_vae_opts", None) is not None:
            return self._vae_opts
        return {x.strip() for x in os.environ.get("LAB_VAE_OPTS", "").split(",") if x.strip()}

    def _vae_decode_split(self, pred) -> list:
        """The same pictures as MuseTalk's VAE.decode_latents (scale, decode, to 0..1, to 8 bit, RGB to BGR), with the 8 bit conversion done on
        the GPU so a quarter of the bytes are copied, and the decode and the copy timed apart (mt.vae_decode, mt.vae_copy).
        Options: channels_last (the decoder's memory layout), cudnn (benchmark autotuning, warmed by warm_vae before calls),
        pinned (copy through pinned memory)."""
        torch = self.torch
        v, opts = self.vae, self.vae_opts()
        if "cudnn" in opts:
            torch.backends.cudnn.benchmark = True
        with timing.stage("mt.vae_decode"):
            lat = (1.0 / v.scaling_factor) * pred.to(dtype=v.vae.dtype)
            if "channels_last" in opts:
                v.vae.to(memory_format=torch.channels_last)
                lat = lat.contiguous(memory_format=torch.channels_last)
            img = v.vae.decode(lat).sample
            img = (img / 2 + 0.5).clamp(0, 1).float()
            u8 = (img * 255).round().to(torch.uint8).permute(0, 2, 3, 1).flip(-1).contiguous()
        with timing.stage("mt.vae_copy"):
            if "pinned" in opts:
                buf = torch.empty(u8.shape, dtype=torch.uint8, pin_memory=True)
                buf.copy_(u8, non_blocking=True)
                torch.cuda.current_stream().synchronize()
                arr = buf.numpy()
            else:
                arr = u8.cpu().numpy()
        return list(arr)

    def warm_vae(self, batches=(8, 16)) -> None:
        """Autotuning and first-use costs of the VAE decode paid before a call, on dummy latents of the real shape (4 x 32 x 32)."""
        if not flags.get("vae_fast"):
            return
        torch = self.torch
        dtype = self.unet.model.dtype
        with torch.no_grad():
            for n in batches:
                self._vae_decode_split(torch.zeros((n, 4, 32, 32), device=self.device, dtype=dtype))

    def probe_batches(self, candidates=(64, 48, 32, 24, 16, 12, 8)) -> dict:
        """Picks the largest batch that fits for the UNet with its VAE decode, the VAE encode and the face parser: each is tried largest
        first with dummy data of the real shapes, an out-of-memory error means the next size down, and a size must also stay within 60 %
        of the free VRAM so a line rendering next to it (spec SP-6) still fits. Called once, after the warm-up line (which shows the
        real tensor shapes). LAB_UNET_BATCH, LAB_VAE_BATCH and LAB_PARSE_BATCH, when set, win over the probe."""
        import os
        from PIL import Image
        torch = self.torch
        if self._shapes is None:
            return {"skipped": "no lip-sync batch seen yet"}
        free0 = torch.cuda.mem_get_info()[0]
        dtype = self.unet.model.dtype

        def peak_of(fn) -> int:
            torch.cuda.synchronize(); torch.cuda.empty_cache(); torch.cuda.reset_peak_memory_stats()
            base = torch.cuda.memory_allocated()
            try:
                with torch.no_grad():
                    fn()
                torch.cuda.synchronize()
                return int(torch.cuda.max_memory_allocated() - base)
            finally:
                torch.cuda.empty_cache()

        def unet_try(n):
            wb = torch.zeros((n,) + self._shapes["wb"], device=self.device, dtype=dtype)
            lb = torch.zeros((n,) + self._shapes["lb"], device=self.device, dtype=dtype)
            return peak_of(lambda: self._unet_decode(wb, lb, dtype))

        crops = np.zeros((256, 256, 3), np.uint8)
        blank = Image.new("RGB", (512, 512))
        info: dict = {}
        for name, env, attr, fn in (("unet_and_decode", "LAB_UNET_BATCH", "batch", unet_try),
                                    ("vae_encode", "LAB_VAE_BATCH", "vae_batch", lambda n: peak_of(lambda: fast.latents_batched(self.vae, torch, [crops] * n, n))),
                                    ("face_parse", "LAB_PARSE_BATCH", "parse_batch", lambda n: peak_of(lambda: self._net_run([blank] * n)))):
            if os.environ.get(env):
                info[name] = {"batch": getattr(self, attr), "source": f"{env} (set by hand)"}
                continue
            n, peak, tried = fast.pick_batch(candidates, fn, free0)
            setattr(self, attr, n)
            info[name] = {"batch": n, "peak_gb": None if peak is None else round(peak / 1e9, 2), "tried": [f"{t[0]}:{t[2]}" for t in tried]}
        info["free_vram_gb_before"] = round(free0 / 1e9, 2)
        return info

    def _lip_frames(self, base: Path, start_s: float, audio: Path, check=None):
        """Task 17: the lip-synced frames (BGR, in order) one by one, as MuseTalk blends them. [check] is called before each batch (it raises
        to cancel). Used by lipsync() (writes a video) and by the frame queue (goes to the compositor in memory)."""
        av = self._avatar(base)
        n = len(av.frames)
        start = int(start_s * FPS) % n
        rot = lambda xs: xs[start:] + xs[:start]   # noqa: E731
        frames, coords, latents, masks, boxes = map(rot, (av.frames, av.coords, av.latents, av.masks, av.mask_boxes))
        self.last_loop_index = start               # the idle-loop frame the first output frame sits on (the matte cache's key)
        dtype = self.unet.model.dtype
        with timing.stage("mt.whisper"):
            feats, length = self.audio.get_audio_feature(str(audio), weight_dtype=dtype)
            chunks = self.audio.get_whisper_chunk(feats, self.device, dtype, self.whisper, length, fps=FPS,
                                                  audio_padding_length_left=2, audio_padding_length_right=2)
        idx = 0
        with self.torch.no_grad():
            for wb, lb in self.datagen(chunks, latents, self.batch):
                if check is not None:
                    check()
                if self._shapes is None:                  # the real tensor shapes, kept for the batch probe (SP-4, task 5)
                    self._shapes = {"wb": tuple(wb.shape[1:]), "lb": tuple(lb.shape[1:])}
                decoded = fast.run_halving(wb.shape[0], lambda a, b, wb=wb, lb=lb: self._unet_decode(wb[a:b], lb[a:b], dtype), self._oom)
                for res in decoded:
                    with timing.stage("mt.blend"):
                        i = idx % n
                        x1, y1, x2, y2 = coords[i]
                        face = cv2.resize(res.astype(np.uint8), (x2 - x1, y2 - y1))
                        out_frame = self.blend(frames[i].copy(), face, coords[i], masks[i], boxes[i])
                    timing.mark("first_frame")           # the first lip-synced frame exists
                    idx += 1
                    yield out_frame

    def lipsync(self, base: Path, start_s: float, audio: Path, out: Path) -> Path:
        silent = out.with_name(out.stem + "_v.mp4")
        writer = None
        for frame in self._lip_frames(base, start_s, audio):
            if writer is None:
                h, w = frame.shape[:2]
                writer = cv2.VideoWriter(str(silent), cv2.VideoWriter_fourcc(*"mp4v"), FPS, (w, h))
            with timing.stage("mt.write"):
                writer.write(frame)
        if writer is None:
            raise RuntimeError("the lip sync made no frames")
        writer.release()
        with timing.stage("mt.mux"):
            # The compositor decodes this file and encodes the final clip, so the picture is not encoded a second time here
            # (flag mux_copy; off = the old libx264 re-encode).
            subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", str(silent), "-i", str(audio)] + encoders.mux_args(flags.get("mux_copy")) + [str(out)], check=True)
        silent.unlink(missing_ok=True)
        return out
