"""Voice cloning for the lab (spec future-self-realistic FR-A.3, FR-A.4).

Chatterbox (resemble-ai, MIT) by default; OpenVoice v2 (myshell-ai, MIT) as the fallback. The voice
"embedding" is built once per session from the user's own 30-60 s sample and kept in memory only.
Each timeline then shifts pitch and pace with ffmpeg: older a little lower and slower, younger a little
higher and quicker.
"""
from __future__ import annotations

import subprocess
from pathlib import Path

import flags
import timing
import voice_fp16
import wavcheck

# (pitch factor, tempo factor) per timeline.
TIMELINE_VOICE = {
    # The declining self: slightly lower, about 8% slower. The healthy self: the cloned voice as it is.
    "declining": (0.97, 0.92),
    "healthy": (1.0, 1.0),
}
SAMPLE_RATE = 24_000


def shift_filter(timeline: str, rate: int = SAMPLE_RATE) -> str:
    """ffmpeg filter that changes pitch by p and pace by t: asetrate scales both, atempo fixes pace."""
    p, t = TIMELINE_VOICE.get(timeline, (1.0, 1.0))
    return f"asetrate={int(rate * p)},aresample={rate},atempo={t / p:.4f}"


def shift(src: Path, timeline: str, out: Path, rate: int = SAMPLE_RATE) -> Path:
    subprocess.run(
        ["ffmpeg", "-y", "-loglevel", "error", "-i", str(src), "-af", shift_filter(timeline, rate), "-ar", str(rate), "-ac", "1", str(out)],
        check=True,
    )
    return out


class ChatterboxVoice:
    """Chatterbox TTS conditioned on the user's sample. One model on the GPU, conditionals per session.

    Spec lab-call-speed SP-2: the T3 token sampler and the S3Gen flow and vocoder run under float16 autocast when the `fp16` flag is on
    (never bf16: the T4 has none); a line that errors or comes out non-finite is redone in float32. Off, `generate` runs as it always did.
    `LAB_FP32_MODULES` (comma list, dotted names under the model, e.g. "s3gen.mel2wav") keeps named modules in float32 inside autocast."""

    SPEC_LINE = "You slept too little this week, and it shows."

    def __init__(self):
        from chatterbox.tts import ChatterboxTTS
        import torch
        import torchaudio

        self.model = ChatterboxTTS.from_pretrained(device="cuda")
        self.torchaudio, self.torch = torchaudio, torch
        self.gate = voice_fp16.Fp16Gate(lambda: torch.autocast("cuda", dtype=torch.float16), enabled=lambda: flags.get("fp16"))
        self._install()

    def _install(self) -> None:
        """Chatterbox 0.1.2 generate = t3.inference, s3gen.inference, watermarker.apply_watermark: each timed, the first two under the gate."""
        import os
        torch, m = self.torch, self.model

        def timed(name, fn):
            def wrapper(*a, **k):
                with timing.stage(name):
                    return fn(*a, **k)
            return wrapper

        m.t3.inference = self.gate.wrap("t3", timed("tts.t3", m.t3.inference))
        m.s3gen.inference = self.gate.wrap("s3gen", timed("tts.s3gen", m.s3gen.inference))
        timing.wrap_timed(m.watermarker, {"apply_watermark": "tts.watermark"})
        islands, missing = [], []
        for dotted in voice_fp16.parse_islands(os.environ.get("LAB_FP32_MODULES")):
            mod = voice_fp16.resolve(m, dotted)
            if mod is None or not hasattr(mod, "forward"):
                missing.append(dotted)
                continue
            mod.forward = voice_fp16.make_island(mod.forward, lambda: torch.autocast("cuda", enabled=False),
                                                 lambda x: x.float() if torch.is_tensor(x) and x.is_floating_point() else x)
            islands.append(dotted)
        print(f"[fp16] Chatterbox: t3 and s3gen wrapped; float32 islands {islands}; not found {missing}", flush=True)

    def embed(self, sample: Path, session_dir: Path) -> object:
        self.model.prepare_conditionals(str(sample), exaggeration=0.4)
        return self.model.conds

    def speak(self, text: str, voice: object, timeline: str, out: Path) -> Path:
        self.model.conds = voice
        with timing.stage("tts.generate"):
            wav = self.gate.run(lambda: self.model.generate(text, exaggeration=0.4, cfg_weight=0.5),
                                lambda w: bool(self.torch.isfinite(w).all()))
        raw = out.with_name(out.stem + "_raw.wav")
        with timing.stage("tts.save"):
            self.torchaudio.save(str(raw), wav, self.model.sr)
        with timing.stage("tts.shift"):
            shift(raw, timeline, out)
        raw.unlink(missing_ok=True)
        return out

    def check_fp16(self, voice: object, workdir: Path) -> dict:
        """Self-check (cell 7d, CHECK = "fp16"): the same line four ways, float32, float16 for both parts, T3 only, S3Gen only, with the
        same random seed. Seconds, NaN, clipping and click numbers of each, the spectral distance to the float32 take, and the WAVs kept in
        /content/compare (LAB_COMPARE_DIR) to listen to. An error in a variant is reported, not raised: that part cannot run in float16."""
        import os
        import time
        torch = self.torch
        dest = Path(os.environ.get("LAB_COMPARE_DIR", "/content/compare"))
        try:
            dest.mkdir(parents=True, exist_ok=True)
        except OSError:
            dest = workdir
        self.model.conds = voice
        saved_parts = self.gate.parts
        out: dict = {}
        base = None
        try:
            for name, parts in (("fp32", ()), ("fp16_all", ("t3", "s3gen")), ("fp16_t3", ("t3",)), ("fp16_s3gen", ("s3gen",))):
                self.gate.parts = parts or saved_parts
                self.gate.active = bool(parts)
                torch.manual_seed(7)
                torch.cuda.synchronize()
                t0 = time.perf_counter()
                try:
                    wav = self.model.generate(self.SPEC_LINE, exaggeration=0.4, cfg_weight=0.5)
                    torch.cuda.synchronize()
                except Exception as e:      # noqa: BLE001
                    out[name] = {"error": f"{type(e).__name__}: {str(e)[:120]}"}
                    continue
                finally:
                    self.gate.active = False
                secs = round(time.perf_counter() - t0, 2)
                x = wav.squeeze(0).float().cpu().numpy()
                res = {"seconds": secs, **wavcheck.measure(x, self.model.sr)}
                if base is None:
                    base = x
                else:
                    res["spectral_distance_to_fp32"] = wavcheck.spectral_distance(base, x)
                path = dest / f"chatterbox_{name}.wav"
                self.torchaudio.save(str(path), wav.float().cpu(), self.model.sr)
                res["wav"] = str(path)
                out[name] = res
        finally:
            self.gate.parts, self.gate.active = saved_parts, False
        out["fallbacks_so_far"] = self.gate.fallbacks
        return {"variants": out}


class OpenVoiceVoice:
    """OpenVoice v2: MeloTTS base voice, then the tone colour converter towards the user's sample."""

    def __init__(self, ckpt_dir: Path):
        from melo.api import TTS
        from openvoice import se_extractor
        from openvoice.api import ToneColorConverter

        self.se_extractor = se_extractor
        self.converter = ToneColorConverter(str(ckpt_dir / "converter" / "config.json"), device="cuda")
        self.converter.load_ckpt(str(ckpt_dir / "converter" / "checkpoint.pth"))
        self.tts = TTS(language="EN", device="cuda")
        self.speaker_id = next(iter(self.tts.hps.data.spk2id.values()))
        import torch
        self.source_se = torch.load(str(ckpt_dir / "base_speakers" / "ses" / "en-default.pth"), map_location="cuda")

    def embed(self, sample: Path, session_dir: Path) -> object:
        se, _ = self.se_extractor.get_se(str(sample), self.converter, target_dir=str(session_dir / "openvoice"), vad=True)
        return se

    def speak(self, text: str, voice: object, timeline: str, out: Path) -> Path:
        base = out.with_name(out.stem + "_base.wav")
        conv = out.with_name(out.stem + "_conv.wav")
        self.tts.tts_to_file(text, self.speaker_id, str(base), speed=1.0)
        self.converter.convert(audio_src_path=str(base), src_se=self.source_se, tgt_se=voice, output_path=str(conv))
        shift(conv, timeline, out)
        base.unlink(missing_ok=True)
        conv.unlink(missing_ok=True)
        return out


def load_voice(openvoice_dir: Path | None = None):
    """Chatterbox, or OpenVoice v2 when Chatterbox cannot load."""
    try:
        return ChatterboxVoice()
    except Exception:   # noqa: BLE001
        if openvoice_dir is None:
            raise
        return OpenVoiceVoice(openvoice_dir)
