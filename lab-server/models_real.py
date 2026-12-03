"""The real GPU models behind server.Models (spec future-self-realistic FR-A). Loaded once by the
notebook and kept in GPU memory. Paths come from environment variables set by lab_server.ipynb.
"""
from __future__ import annotations

import os
import subprocess
from pathlib import Path

from aging import Ager
from composite import Compositor
from lipsync import LipSyncer
from motion import Animator
from voice import load_voice

HERE = Path(__file__).parent


def _env(name: str, default: str) -> Path:
    return Path(os.environ.get(name, default))


class RealModels:
    def __init__(self, ager, voice, animator, lips, comp, gpu: str):
        self.ager, self.voice_model, self.animator, self.lips, self.comp, self.gpu = ager, voice, animator, lips, comp, gpu

    @classmethod
    def load(cls) -> "RealModels":
        import torch

        w = _env("LAB_WEIGHTS", "/content/weights")
        use_fading = os.environ.get("USE_FADING") == "1"
        landmarker = w / "face_landmarker.task"
        ager = Ager(
            sam_dir=_env("SAM_DIR", "/content/SAM"), sam_ckpt=w / "sam_ffhq_aging.pt", face_landmarker=landmarker,
            fading_dir=_env("FADING_DIR", "/content/FADING") if use_fading else None,
            fading_ckpt=(w / "fading_specialized") if use_fading else None,
        )
        ov = _env("OPENVOICE_DIR", "/content/OpenVoice/checkpoints_v2")
        voice = load_voice(ov if ov.exists() else None)
        animator = Animator(_env("LIVEPORTRAIT_DIR", "/content/LivePortrait"))
        lips = LipSyncer(_env("MUSETALK_DIR", "/content/MuseTalk"), face_landmarker=landmarker)
        comp = Compositor(w / "selfie_segmenter.tflite")
        comp.encoder.probe()          # spec lab-call-speed SP-5: one test encode at start; the log says h264_nvenc or why libx264
        # Spec lab-call-speed SP-1: stage timers wait for the GPU at both ends, so a stage's seconds are its own (a few ms each).
        if os.environ.get("LAB_TIMING_SYNC", "1") == "1":
            import timing
            timing.set_sync(torch.cuda.synchronize)
        return cls(ager, voice, animator, lips, comp, torch.cuda.get_device_name(0))

    # ---------------------------------------------------------------- server.Models

    def status(self) -> dict:
        return {"ready": True, "gpu": self.gpu, "models": {"aging": "FADING" if self.ager.fading_ckpt else "SAM",
                "voice": type(self.voice_model).__name__, "motion": "LivePortrait", "lipsync": "MuseTalk v1.5",
                "composite": "MediaPipe selfie (packed alpha)", "encoder": self.comp.encoder.describe()}, "age_check": not self._age_failed}

    def age(self, photo, chronological, target, out):
        return self.ager.age(photo, chronological, target, out)

    def voice(self, sample, session_dir):
        return self.voice_model.embed(sample, session_dir)

    def tts(self, text, voice, timeline, out):
        return self.voice_model.speak(text, voice, timeline, out)

    # ---------------------------------------------------------------- the phone cache (spec lab-call-phone-cache)

    def save_voice_conds(self, voice, out):
        """Chatterbox conditioning -> one safetensors file (never a pickle)."""
        import voice_conds
        if not hasattr(voice, "t3"):
            raise RuntimeError("voice_conds needs the Chatterbox voice")
        return voice_conds.dump(voice_conds.from_chatterbox(voice), out)

    def load_voice_conds(self, path):
        import voice_conds
        return voice_conds.to_chatterbox(voice_conds.load(path))

    def animate(self, face, driving, seconds, out, profile="healthy"):
        return self.animator.animate(face, driving, seconds, out, profile)

    def prepare_avatar(self, base, should_yield=None):
        """Task 14: the lip-sync avatar of an idle loop, made ahead of the first line."""
        res = self.lips.prepare_avatar(base, should_yield)
        if res in ("ready", "cached"):
            import flags
            if flags.get("matte_cache"):
                try:
                    self.comp.loop_mattes(base)          # task 16: the cut-out mattes of the loop, once, before calls (CPU, about 3 s)
                except Exception as e:      # noqa: BLE001 - made on the first line instead
                    print(f"[matte-cache] prep skipped: {type(e).__name__}", flush=True)
        return res

    def forget_avatars(self, root):
        self.comp.forget_mattes(root)
        return self.lips.forget_avatars(root)

    def lipsync_pack(self, base, start_s, audio, out, check=None):
        """Tasks 16-18: one sentence from the idle loop [base] to the packed clip [out]. With the frame_queue flag the lip-synced frames go
        to the compositor in memory (no intermediate video), overlapped with MuseTalk when overlap_composite is on, with the cached
        matte of each loop frame when matte_cache is on. Without it: lipsync(), then composite(), as before. [check] raises to cancel."""
        import flags
        if not flags.get("frame_queue"):
            person = self.lipsync(base, start_s, audio, out.with_name(out.stem + "_p.mp4"))
            try:
                return self.composite(person, audio, out)
            finally:
                person.unlink(missing_ok=True)
        matte_of = None
        if flags.get("matte_cache"):
            try:
                mattes = self.comp.loop_mattes(base)
                n = len(self.lips._avatar(base).frames)
                if len(mattes) == n:
                    first = int(start_s * 25) % n
                    matte_of = lambda i: mattes[(first + i) % n].astype("float32") / 255.0      # noqa: E731
            except Exception as e:      # noqa: BLE001 - segmented per frame as before
                print(f"[matte-cache] not used: {type(e).__name__}: {str(e)[:100]}", flush=True)
        frames = self.lips._lip_frames(base, start_s, audio, check)
        return self.comp.composite_frames(frames, audio, out, None, overlap=flags.get("overlap_composite"), matte_of=matte_of, check=check)

    def check_vae(self, face, track, workdir):
        """Task 15 self-check: the VAE decode variants, seconds, peak VRAM and picture differences."""
        import speedchecks
        return speedchecks.check_vae(self.lips)

    def check_pack(self, face, track, workdir):
        """Task 16 self-check: the CPU and the GPU pack of the same frames."""
        import speedchecks
        return speedchecks.check_pack(self, face, track, workdir)

    def check_matte(self, face, track, workdir, voice):
        """Task 16 self-check: cached against fresh mattes on a lip-synced sentence, with side-by-side pictures."""
        import speedchecks
        return speedchecks.check_matte(self, face, track, workdir, voice)

    def check_pipeline(self, face, track, workdir, voice):
        """Tasks 16-18 self-check: one sentence through each pipeline config, seconds, VRAM, RAM and picture differences."""
        import speedchecks
        return speedchecks.check_pipeline(self, face, track, workdir, voice)

    def lipsync(self, base, start_s, audio, out):
        return self.lips.lipsync(base, start_s, audio, out)

    def composite(self, person, audio, out, breath=None):
        return self.comp.composite(person, audio, out, breath)

    def age_voice(self, src, out, looks, real, seed):
        """RR-1: the aged WAV; returns the settings used (a dict for call_meta.json)."""
        import aged_voice
        import timing
        with timing.stage("age_voice.compute"):
            return aged_voice.as_dict(aged_voice.age_voice(src, out, looks, real, seed))

    def check_source_cache(self, face, track, workdir):
        """SP-3 self-check (cell 7d): the same line with the LivePortrait source cache off and on, frames compared."""
        return self.animator.check_source_cache(face, track, workdir)

    def check_fp16(self, face, track, workdir, voice):
        """SP-2 self-check (cell 7d): the same line in float32 and in float16, numbers and WAVs."""
        if not hasattr(self.voice_model, "check_fp16"):
            raise RuntimeError("the fp16 check needs the Chatterbox voice")
        return self.voice_model.check_fp16(voice, workdir)

    def free_vram_bytes(self):
        """SP-6: free GPU memory, for the overlap guard."""
        import torch
        return torch.cuda.mem_get_info()[0]

    def get_batches(self):
        return self.lips.get_batches()

    def set_batches(self, sizes):
        return self.lips.set_batches(sizes)

    def probe_batches(self):
        """SP-4 task 5: the batch sizes that fit this GPU (MuseTalk's UNet and decode, VAE encode, face parser), logged with its name."""
        info = self.lips.probe_batches()
        info["gpu"] = self.gpu
        return info

    def check_fast_prep(self, face, track, workdir):
        """SP-4 self-check (cell 7d): MuseTalk's prep of one line's frames, per frame and batched, compared."""
        moving = self.animator.animate_track(face, track, workdir / "moving.mp4")
        return self.lips.check_fast_prep(moving)

    def animate_track(self, face, track, out):
        """RR-2: LivePortrait driven by a generated motion track."""
        return self.animator.animate_track(face, track, out)

    def voice_only(self, idle_composite, start_s, audio, out):
        """The idle loop from [start_s] with the voice over it (the 90 s timeout path)."""
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-stream_loop", "-1", "-ss", f"{start_s:.2f}", "-i", str(idle_composite),
                        "-i", str(audio), "-map", "0:v", "-map", "1:a", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac",
                        "-shortest", "-movflags", "+faststart", str(out)], check=True)
        return out

    def silent_segment(self, idle_composite, start_s, seconds, out):
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-ss", f"{start_s:.2f}", "-t", f"{seconds:.2f}", "-i", str(idle_composite),
                        "-c:v", "libx264", "-pix_fmt", "yuv420p", "-an", "-movflags", "+faststart", str(out)], check=True)
        return out

    def extract_audio(self, video, out):
        """The voice from the script video (FSV2-4): 24 kHz mono WAV."""
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", str(video), "-vn", "-ac", "1", "-ar", "24000", str(out)], check=True)
        return out

    def duration(self, media):
        r = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", str(media)],
                           check=True, capture_output=True, text=True)
        return float(r.stdout.strip() or 0)

    # ---------------------------------------------------------------- the under-18 check (FSV2-8.5)

    _age_app = None
    _age_failed = False

    def estimate_age(self, photo):
        """The face's estimated age from InsightFace's genderage head (buffalo_l; same non-commercial
        research licence as LivePortrait's InsightFace models). None when it cannot run, and then
        /health shows age_check false."""
        if self._age_failed:
            return None
        try:
            import cv2
            if self._age_app is None:
                from insightface.app import FaceAnalysis
                app = FaceAnalysis(name="buffalo_l", allowed_modules=["detection", "genderage"],
                                   providers=["CUDAExecutionProvider", "CPUExecutionProvider"])
                app.prepare(ctx_id=0, det_size=(640, 640))
                self._age_app = app
            faces = self._age_app.get(cv2.imread(str(photo)))
            if not faces:
                return None
            big = max(faces, key=lambda f: (f.bbox[2] - f.bbox[0]) * (f.bbox[3] - f.bbox[1]))
            return float(big.age)
        except Exception:      # noqa: BLE001 - never leak details
            self._age_failed = True
            return None




