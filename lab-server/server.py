"""Hauntspan lab server (spec future-self-realistic FR-A).

FastAPI app that turns one photo, a 10 s selfie video and a voice sample into a talking, aged "future
you" in a haunted study. The heavy models are injected ([Models]), so tests run with fakes and the
Colab notebook passes the real GPU models from models_real.py.

Privacy: no logging of requests or bodies (uvicorn access log off, no prints of user data); every
upload and render sits in one session folder, wiped on DELETE, after 2 hours, and at shutdown.
"""
from __future__ import annotations

import atexit
import asyncio
import collections
import concurrent.futures as cf
import hashlib
import hmac
import inspect
import json
import os
import re
import secrets
import shutil
import threading
import time
import traceback
from pathlib import Path
from typing import Iterator, Protocol

from fastapi import Depends, FastAPI, File, Form, Header, HTTPException, Request, UploadFile
from fastapi.responses import FileResponse, JSONResponse, StreamingResponse
from pydantic import BaseModel, Field

from cache import TIMELINES, Session, SessionStore, clip_key, split_sentences, valid_clip_name
import archive
import captions
import flags
import timing
import voice as voice_mod

SENTENCE_TIMEOUT_S = 90.0
MAX_SENTENCES = 6
MAX_SENTENCE_CHARS = 400
MAX_UPLOAD_BYTES = 80 * 1024 * 1024
IDLE_SECONDS = 10.0          # the footage-driven base clip (fallback path)
IDLE_LOOP_S = 8.0            # the generated idle loop (spec real-call-realism RR-2.2)
# Spec lab-call-phone-cache: bump when a cached item's layout or recipe changes (every phone rebuilds it).
CACHE_FORMAT = "cache-1"


def age_voice_on() -> bool:
    """RR-1.5: env AGE_VOICE, default on."""
    return os.environ.get("AGE_VOICE", "1") != "0"


def idle_life_on() -> bool:
    """RR-2: env IDLE_LIFE, default on."""
    return os.environ.get("IDLE_LIFE", "1") != "0"


def _seed(key: str) -> int:
    return int(key[:8], 16)


def _note(tag: str, e: Exception) -> None:
    print(f"[{tag}] fallback: {type(e).__name__}: {str(e)[:120]}", flush=True)


def mark(progress: dict | None, stage: str, tag: str = "") -> None:
    """Spec lab-call-stuck-filler LS-3: which stage a sentence is in, with the time since the last one. Never the
    sentence text, the token or the voice. Spec lab-call-no-answer NA-1: the one place every stage starts, so it is also
    where a cancelled request stops (a stage that is already running finishes; the next one does not start)."""
    if progress is None:
        return
    cancel = progress.get("cancel")
    if cancel is not None and cancel.is_set():
        raise SpeakCancelled()
    now = time.time()
    last, prev = progress.get("t", now), progress.get("stage", "start")
    progress["stage"], progress["t"] = stage, now
    secs = progress.setdefault("secs", {})
    secs[prev] = secs.get(prev, 0.0) + (now - last)
    print(f"[speak] {tag} {prev} done in {now - last:.1f} s -> {stage}", flush=True)


class SpeakCancelled(BaseException):
    """A /speak request was cancelled (a newer one, the phone left, or POST /speak/cancel). A BaseException so the
    'fall back to the old path' handlers (except Exception) never swallow it."""


class SpeakJob:
    """One /speak request: its lines so far (append only), so a repeated request id gets the same job, not a new render."""

    def __init__(self, rid: str):
        self.id = rid
        self.cancel = threading.Event()
        self.lock = threading.Lock()
        self.lines: list[bytes] = []
        self.done = False
        self.state = "running"          # running | done | cancelled | failed
        self.readers = 0
        self.started = time.time()

    def emit(self, obj: dict) -> None:
        with self.lock:
            self.lines.append((json.dumps(obj) + "\n").encode())

    def leave(self) -> None:
        """A reader left (finished or disconnected). The last one leaving before the job is done cancels it."""
        with self.lock:
            self.readers -= 1
            if self.readers <= 0 and not self.done:
                self.cancel.set()


REQUEST_ID = re.compile(r"^[A-Za-z0-9_.-]{1,40}$")


def stage_error(progress: dict | None, e: BaseException) -> dict:
    """LS-3: the JSON the app gets for a failed sentence; the full traceback goes to the server log."""
    traceback.print_exc()
    return {"stage": (progress or {}).get("stage", "unknown"), "error": f"{type(e).__name__}: {str(e)[:200]}"}

# Filler clips per timeline (FR-A.5): (name, text or None for a silent clip, seconds when silent).
FILLERS: list[tuple[str, str | None, float]] = [
    ("filler_remember", "Hmm... let me remember.", 0.0),
    ("filler_sigh", "Haaah...", 0.0),
    ("filler_nod", None, 2.0),
    ("filler_ah", "Ah.", 0.0),
]


THINK_COUNT = 3
BG_QUIET_S = 20.0      # background renders wait this long after the last call line (fix 3 Dec)
BG_TRIES = 30          # real give-ways to a call line, per sentence
BG_DEADLINE_S = 600.0  # one clock for all waiting of a background render (task 13)
THINK_SECONDS = 2.5
THINK_SPOTS = (0.35, 0.65, 0.95)       # where in the idle clip each thinking clip starts (fraction of the free length)


def render_think_clips(s: Session, tl: str, idle: Path, gpu, models) -> None:
    """Task 11: THINK_COUNT silent clips cut from different places of the future's idle clip (the same cheap cut as the nod: face and
    idle only, no voice, so they carry no age). They are listed in the session's clips as think_0.. and the phone plays them after
    its two fillers while an answer renders. Never fails the build: any problem logs a line and the call goes on without them."""
    if not flags.get("think_clips"):
        return
    try:
        dur = float(models.duration(idle))
        if dur < THINK_SECONDS + 0.5:
            print(f"[think] {tl}: idle clip too short ({dur:.1f} s), no thinking clips", flush=True)
            return
        t0 = time.time()
        for i in range(THINK_COUNT):
            out = s.path(f"{tl}_think_{i}.mp4")
            if not out.exists():
                gpu.submit(models.silent_segment, idle, (dur - THINK_SECONDS) * THINK_SPOTS[i], THINK_SECONDS, out).result()
            s.clips[tl][f"think_{i}"] = out.name
        print(f"[think] {tl}: {THINK_COUNT} thinking clips in {time.time() - t0:.1f} s", flush=True)
    except Exception as e:     # noqa: BLE001 - optional extra
        print(f"[think] {tl}: skipped ({type(e).__name__}: {str(e)[:120]})", flush=True)
        for i in range(THINK_COUNT):
            s.clips.get(tl, {}).pop(f"think_{i}", None)

MIN_AGE = 18.0


class Cancelled(Exception):
    """The session was wiped: its GPU work stops (spec future-self-background-preparation BP-16)."""


class GuardedPool(timing.CtxPool):
    """The GPU pool. A task whose Path arguments lie in a wiped session's folder raises [Cancelled] when its turn comes instead of
    running, so a cancelled build stops after the stage in progress (a running stage cannot be stopped half way) and its queued
    work (fillers, think clips, lip-sync bases, avatars, the warm-up line, prerenders) never reaches the GPU."""

    KEEP = 500

    def __init__(self, *a, **k):
        super().__init__(*a, **k)
        self._cancelled: dict[str, float] = {}       # session folder -> when it was cancelled
        self._lock = threading.Lock()

    def cancel_root(self, root) -> None:
        with self._lock:
            self._cancelled[str(root)] = time.time()
            while len(self._cancelled) > self.KEEP:
                self._cancelled.pop(next(iter(self._cancelled)))

    def cancelled_at(self, root) -> float | None:
        with self._lock:
            return self._cancelled.get(str(root))

    def _hit(self, args) -> str | None:
        with self._lock:
            roots = list(self._cancelled)
        for x in args:
            if isinstance(x, Path):
                p = str(x)
                for r in roots:
                    if p == r or p.startswith(r + os.sep) or p.startswith(r + "/"):
                        return r
        return None

    # Spec lab-call-startup-latency task 12: how long each GPU job waited for the one GPU worker (submit to start). Only seconds and
    # the function name, never a path or text. A bounded list; the live-reply wait behind a running stage is read from it.
    WAITS_KEEP = 400
    waits: "collections.deque" = collections.deque(maxlen=WAITS_KEEP)

    def submit(self, fn, /, *args, **kwargs):
        t_submit = time.time()
        name = getattr(fn, "__name__", "job")

        def guarded(*a, **kw):
            t_start = time.time()
            r = self._hit(list(a) + list(kw.values()))
            if r is not None:
                raise Cancelled(Path(r).name[:6])
            try:
                return fn(*a, **kw)
            finally:
                GuardedPool.waits.append((t_start, round(t_start - t_submit, 3), round(time.time() - t_start, 3), name))
        return super().submit(guarded, *args, **kwargs)


def status_stage(s: Session) -> str:
    """The loading screen's stage: aging, voice, motion, fillers or done (FSV2-5.2)."""
    if s.done:
        return "done"
    st = s.stage or ""
    for prefix, out in (("aging", "aging"), ("voice", "voice"), ("motion", "motion"), ("idle", "motion"), ("fillers", "fillers")):
        if st.startswith(prefix):
            return out
    return "aging"


class Models(Protocol):
    """What the server needs from the GPU side. Every method writes its output file and returns it."""

    def status(self) -> dict: ...
    def age(self, photo: Path, chronological: float, target: float, out: Path) -> Path: ...
    def voice(self, sample: Path, session_dir: Path) -> object: ...
    def tts(self, text: str, voice: object, timeline: str, out: Path) -> Path: ...
    def animate(self, face: Path, driving: Path, seconds: float, out: Path, profile: str = "healthy") -> Path: ...
    # Optional: def estimate_age(self, photo: Path) -> float | None  (the under-18 check, FSV2-8.5)
    def lipsync(self, base: Path, start_s: float, audio: Path, out: Path) -> Path: ...
    def composite(self, person: Path, audio: Path | None, out: Path) -> Path: ...
    def voice_only(self, idle_composite: Path, start_s: float, audio: Path, out: Path) -> Path: ...
    def silent_segment(self, idle_composite: Path, start_s: float, seconds: float, out: Path) -> Path: ...
    def duration(self, media: Path) -> float: ...


class SpeakRequest(BaseModel):
    session_id: str
    timeline: str
    sentences: list[str] = Field(default_factory=list)
    request_id: str | None = None          # spec lab-call-no-answer NA-1: optional, the lab makes one when it is missing


class SelfCheckRequest(BaseModel):
    session_id: str
    timeline: str
    name: str                              # "source_cache", "fast_prep" (spec lab-call-speed); later tasks add theirs


class CancelRequest(BaseModel):
    session_id: str
    request_id: str | None = None          # missing: every running request of the session


class PrerenderItem(BaseModel):
    key: str
    sentences: list[str]


class PrerenderRequest(BaseModel):
    session_id: str
    timeline: str
    items: list[PrerenderItem]


def create_app(models: Models, store: SessionStore, token: str, sentence_timeout: float = SENTENCE_TIMEOUT_S) -> FastAPI:
    app = FastAPI(title="Hauntspan lab", docs_url=None, redoc_url=None, openapi_url=None)
    # One GPU: model work runs on a single worker so jobs never fight for memory.
    gpu = GuardedPool(max_workers=1, thread_name_prefix="gpu")
    # Spec future-self-background-preparation BP-16: a wiped session (DELETE, close, /data, grace, deadline, expiry) is marked
    # first, so its running build stops before its next GPU stage and its queued GPU work never runs.
    store.on_wipe.append(gpu.cancel_root)
    # Task 14: a wiped session (close, 15 min idle, expiry, deletion) drops its avatars from memory too.
    store.on_wipe.append(lambda root: getattr(models, "forget_avatars", lambda r: 0)(str(root) + os.sep))
    # CPU work (the parselmouth ageing) runs here, so the GPU queue is never held by it (spec lab-call-phone-cache PC-5).
    cpu = timing.CtxPool(max_workers=2, thread_name_prefix="cpu")
    setup_pool = cf.ThreadPoolExecutor(max_workers=1, thread_name_prefix="setup")
    prerender_jobs: dict[str, dict] = {}
    jobs_lock = threading.Lock()

    def auth(x_lab_token: str | None = Header(default=None)) -> None:
        if not token or not x_lab_token or not hmac.compare_digest(x_lab_token, token):
            raise HTTPException(status_code=401, detail="unauthorized")

    def session_or_404(sid: str) -> Session:
        s = store.get(sid)
        if s is None:
            raise HTTPException(status_code=404, detail="no such session")
        return s

    def url(s: Session, name: str) -> str:
        return f"/clips/{s.id}/{name}"

    meta_lock = threading.Lock()

    def update_meta(s: Session, section: str, tl: str, data: dict) -> None:
        """call_meta.json in the session folder (RR-1.6, RR-2): {section: {timeline: data}}."""
        with meta_lock:
            p = s.path("call_meta.json")
            try:
                meta = json.loads(p.read_text())
            except (OSError, ValueError):
                meta = {}
            meta.setdefault(section, {})[tl] = data
            p.write_text(json.dumps(meta))

    def composite_with(person: Path, audio: Path | None, out: Path, breath=None) -> Path:
        """Breathing goes to the compositor only when its composite accepts it (the test fakes do not)."""
        if breath is not None and "breath" in inspect.signature(models.composite).parameters:
            return models.composite(person, audio, out, breath=breath)
        return models.composite(person, audio, out)

    def render_idle_loop(s: Session, tl: str, face: Path, age: float | None = None) -> Path:
        """RR-2.2: the 8 s generated idle loop, composited with breathing, under the old idle file name. [age]: the
        bucket age for a cached build (spec lab-call-phone-cache PC-4), else the exact looks age."""
        import aged_voice, life
        st = aged_voice.strength(age if age is not None else s.ages[tl], s.ages.get("chronological", s.ages[tl]))
        tr = life.track(IDLE_LOOP_S, life.FPS, _seed(clip_key(s.id, tl, "idle")), st, loop=True)
        raw = gpu.submit(models.animate_track, face, tr, s.path(f"{tl}_idleraw.mp4")).result()
        clip = gpu.submit(composite_with, raw, None, s.path(f"{tl}_idle.mp4"), tr.breath).result()
        raw.unlink(missing_ok=True)
        update_meta(s, "idle_life", tl, tr.meta())
        return clip

    def lip_base(s: Session, tl: str) -> Path | None:
        """The raw (not composited) 8 s generated idle loop of [tl] for idle_lipsync, made once per session from its face (the same
        idle life as the idle clip: blinks, head, at the exact looks age's strength). None when this lab cannot make it."""
        p = s.path(f"{tl}_lipbase.mp4")
        if p.exists():
            return p
        face = s.path(f"{tl}_face.png")
        if not face.exists() or not hasattr(models, "animate_track"):
            return None
        import aged_voice, life
        age = s.ages.get(tl)
        if age is None:
            return None
        st = aged_voice.strength(age, s.ages.get("chronological", age))
        tr = life.track(IDLE_LOOP_S, life.FPS, _seed(clip_key(s.id, tl, "lipbase")), st, loop=True)
        t0 = time.time()
        gpu.submit(models.animate_track, face, tr, p).result()
        print(f"[lipbase] {s.id[:6]} {tl}: idle loop for lip sync in {time.time() - t0:.1f} s", flush=True)
        return p

    def prepare_lip_bases(s: Session) -> None:
        """idle_lipsync: make both futures' lip-sync loops right after setup, so the first line does not pay for them."""
        if not flags.get("idle_lipsync"):
            return
        for tl in TIMELINES:
            try:
                lip_base(s, tl)
            except Exception as e:     # noqa: BLE001 - made on the first line instead, or the word-timed path
                print(f"[lipbase] {s.id[:6]} {tl}: skipped ({type(e).__name__})", flush=True)
        # Task 14: the first future's avatar before 'ready' (the setup waits for it), the other one in the background after.
        first, *rest = TIMELINES
        try:
            prepare_avatar(s, first)
        except Exception as e:     # noqa: BLE001 - made on the first line instead
            print(f"[avatar] {s.id[:6]} {first}: skipped ({type(e).__name__})", flush=True)
        for tl in rest:
            threading.Thread(target=background_avatar, args=(s, tl), daemon=True, name="avatar-bg").start()

    def prepare_avatar(s: Session, tl: str, background: bool = False) -> str:
        """Task 14: the lip-sync avatar (detect, parse and VAE of every idle-loop frame) of [tl], made ahead. One at a time per
        session, so two requests never do the same GPU work. A background one stops within one piece when a call line arrives."""
        fn = getattr(models, "prepare_avatar", None)
        if fn is None or not flags.get("avatar_prep"):
            return "off"
        if tl in s.avatars_ready:
            return "cached"
        if not s.avatar_lock.acquire(blocking=False):
            return "busy"
        try:
            if tl in s.avatars_ready:
                return "cached"
            base = lip_base(s, tl)
            if base is None:
                return "no-base"
            def stop() -> bool:
                if not s.root.exists() or gpu.cancelled_at(s.root) is not None:
                    return True
                if background:
                    with calls_lock:
                        return calls["running"] > 0
                return False
            t0 = time.time()
            res = gpu.submit(fn, base, stop).result()
            if res in ("ready", "cached"):
                s.avatars_ready.add(tl)
            print(f"[avatar] {s.id[:6]} {tl}: {res} in {time.time() - t0:.1f} s{' (background)' if background else ''}", flush=True)
            return res
        finally:
            s.avatar_lock.release()

    def background_avatar(s: Session, tl: str) -> None:
        """Task 14: the second future's avatar after setup. Starts only when no call is busy, gives way within one piece, retries one
        failure once, and never runs past BG_DEADLINE_S or BG_TRIES give-ways."""
        deadline = time.monotonic() + BG_DEADLINE_S
        fails = yields = 0
        while time.monotonic() < deadline and s.root.exists():
            if call_busy(s):
                time.sleep(0.5)
                continue
            try:
                res = prepare_avatar(s, tl, background=True)
            except Cancelled:
                print(f"[avatar] {s.id[:6]} {tl}: stopped, the session was cancelled", flush=True)
                return
            except Exception as e:     # noqa: BLE001 - the first line makes it instead
                fails += 1
                print(f"[avatar] {s.id[:6]} {tl}: failed ({type(e).__name__}){', giving up' if fails > 1 else ', one retry'}", flush=True)
                if fails > 1:
                    return
                continue
            if res == "yielded":
                yields += 1
                if yields >= BG_TRIES:
                    print(f"[avatar] {s.id[:6]} {tl}: stopped after {yields} give-ways to call lines", flush=True)
                    return
                continue
            if res != "busy":
                return
            time.sleep(0.5)
        print(f"[avatar] {s.id[:6]} {tl}: stopped ({'session ended' if not s.root.exists() else 'deadline'})", flush=True)

    # ------------------------------------------------------------------ health

    recent_timings: collections.deque = collections.deque(maxlen=60)

    def memory_now() -> dict:
        """Task 12: RAM and VRAM now, numbers only (to read why a lab stopped answering)."""
        out: dict = {}
        try:
            info = {}
            for line in Path("/proc/meminfo").read_text().splitlines()[:6]:
                k, v = line.split(":", 1); info[k] = int(v.split()[0])
            out["ram_free_mb"] = info.get("MemAvailable", 0) // 1024
            out["ram_total_mb"] = info.get("MemTotal", 0) // 1024
        except Exception:      # noqa: BLE001 - not on this system
            pass
        try:
            free = getattr(models, "free_vram_bytes", None)
            if free is not None:
                out["vram_free_mb"] = int(free() // 1e6)
        except Exception:      # noqa: BLE001
            pass
        return out

    @app.get("/health", dependencies=[Depends(auth)])
    def health() -> dict:
        return {**models.status(), "versions": cache_versions(), "speak_fallback_s": sentence_timeout, "warmup": dict(warm),
                "memory": memory_now(), "gpu_queue": gpu._work_queue.qsize()}

    @app.get("/timings", dependencies=[Depends(auth)])
    def get_timings() -> list:
        """Task 12: the last /speak timing reports (stage seconds, GPU wait, VRAM peak). No text, no ids beyond a short tag."""
        return list(recent_timings)

    @app.get("/flags", dependencies=[Depends(auth)])
    def get_flags() -> dict:
        """Spec lab-call-speed: the speed flags as they are now (the benchmark cell reads and flips them; not in the Worker's list)."""
        return flags.snapshot()

    @app.post("/flags", dependencies=[Depends(auth)])
    def set_flags(changes: dict) -> dict:
        try:
            return flags.update(changes)
        except KeyError as e:
            raise HTTPException(status_code=400, detail=f"unknown flag {e.args[0]}") from e
        except TypeError as e:
            raise HTTPException(status_code=400, detail=f"flag {e.args[0]} must be true or false") from e

    @app.get("/batches", dependencies=[Depends(auth)])
    def get_batches() -> dict:
        """Spec lab-call-speed task 5: the MuseTalk batch sizes in use (local, not in the Worker's list)."""
        fn = getattr(models, "get_batches", None)
        if fn is None:
            raise HTTPException(status_code=501, detail="this lab has no batch sizes")
        return fn()

    @app.post("/batches", dependencies=[Depends(auth)])
    def set_batches(sizes: dict) -> dict:
        fn = getattr(models, "set_batches", None)
        if fn is None:
            raise HTTPException(status_code=501, detail="this lab has no batch sizes")
        try:
            return gpu.submit(fn, sizes).result()
        except ValueError as e:
            raise HTTPException(status_code=400, detail=f"bad batch size {e.args[0]}") from e

    # name -> (the models' method, whether it also takes the session's voice)
    SELF_CHECKS = {"source_cache": ("check_source_cache", False), "fast_prep": ("check_fast_prep", False), "fp16": ("check_fp16", True),
                   "vae": ("check_vae", False), "pack": ("check_pack", False), "matte": ("check_matte", True), "pipeline": ("check_pipeline", True)}

    @app.post("/selfcheck", dependencies=[Depends(auth)])
    def selfcheck(req: SelfCheckRequest) -> dict:
        """Spec lab-call-speed: a local check the benchmark cell asks for, run on one session's face (not in the Worker's list).
        source_cache: the same face and motion track rendered with the LivePortrait source cache off and on, frames compared.
        session_id "latest": the newest finished session (for Modal, where the benchmark cell cannot read the session folders)."""
        if req.session_id == "latest":
            newest = store.newest_done()
            if newest is None:
                raise HTTPException(status_code=409, detail="no finished session yet")
            req = req.model_copy(update={"session_id": newest.id})
        s = session_or_404(req.session_id)
        entry = SELF_CHECKS.get(req.name)
        method, wants_voice = entry if entry else (None, False)
        if method is None:
            raise HTTPException(status_code=400, detail=f"unknown check {req.name}")
        fn = getattr(models, method, None)
        if fn is None:
            raise HTTPException(status_code=501, detail="this lab has no such check")
        face = s.path(f"{req.timeline}_face.png")
        if req.timeline not in TIMELINES or not s.done or not face.exists():
            raise HTTPException(status_code=409, detail="the session has no face for that timeline yet")
        import life
        work = s.path("selfcheck")
        work.mkdir(exist_ok=True)
        if not s.render_lock.acquire(timeout=60):
            raise HTTPException(status_code=409, detail="a request is rendering")
        try:
            args = (face, life.track(2.0, life.FPS, 7, 0.5), work) + ((s.voice,) if wants_voice else ())
            return gpu.submit(fn, *args).result()
        finally:
            s.render_lock.release()
            shutil.rmtree(work, ignore_errors=True)

    def cache_versions() -> dict:
        """Spec lab-call-phone-cache PC-2: what each cached item kind was built with. A phone item with another version
        is rebuilt whole, never mixed."""
        st = models.status() if hasattr(models, "status") else {}
        m = st.get("models", {}) if isinstance(st, dict) else {}
        return {
            "voice_conds": f"{m.get('voice', 'voice')}/{CACHE_FORMAT}",
            "face": f"{m.get('aging', 'aging')}/{CACHE_FORMAT}",
            "idle": f"{m.get('motion', 'motion')}+{m.get('composite', 'composite')}/life-1/{CACHE_FORMAT}",
            "filler_take": f"{m.get('voice', 'voice')}/raw/{CACHE_FORMAT}",
            # PC-9.1: a rendered filler clip depends on the voice, the aging, the motion and the composite code.
            "filler_clip": f"{m.get('voice', 'voice')}+{m.get('aging', 'aging')}+{m.get('motion', 'motion')}+{m.get('composite', 'composite')}/life-1/clip/{CACHE_FORMAT}",
        }

    # ------------------------------------------------------------------ setup

    def save_upload(f: UploadFile, dest: Path) -> Path:
        size = 0
        with dest.open("wb") as out:
            while chunk := f.file.read(1024 * 1024):
                size += len(chunk)
                if size > MAX_UPLOAD_BYTES:
                    raise HTTPException(status_code=413, detail="upload too large")
                out.write(chunk)
        return dest

    def check_cancel(s: Session) -> None:
        if gpu.cancelled_at(s.root) is not None:
            raise Cancelled(s.id[:6])

    def start_build(s: Session) -> None:
        """BP-14, BP-15: the grace period and the deadline count from here."""
        now = time.time()
        s.build_started, s.last_poll, s.poll_gap_max = now, now, 0.0

    def build_ready_line(s: Session) -> None:
        """BP-15: the measured build time (sets PREP_DEADLINE_S) and the longest poll gap (checks the grace period)."""
        if s.build_started:
            print(f"[setup] {s.id[:6]} ready in {time.time() - s.build_started:.1f} s, longest poll gap {s.poll_gap_max:.0f} s", flush=True)

    def build_cancelled_line(s: Session) -> None:
        """BP-16: how long the GPU kept working after the cancel (the stage in progress had to finish)."""
        at = gpu.cancelled_at(s.root)
        lat = f"{time.time() - at:.1f} s after the cancel" if at else "at once"
        took = f"{time.time() - s.build_started:.0f} s into the build" if s.build_started else ""
        print(f"[setup] {s.id[:6]} cancelled ({s.cancel_reason}) {took}, stopped {lat}, at {s.stage}", flush=True)

    def run_setup(s: Session, photo: Path, driving: Path, sample: Path) -> None:
        try:
            check_cancel(s)
            steps = 1 + len(TIMELINES) * (3 + len(FILLERS))
            done = 0

            def step(stage: str) -> None:
                nonlocal done
                done += 1
                s.stage, s.progress = stage, min(0.99, done / steps)

            s.stage = "voice"
            s.voice = gpu.submit(models.voice, sample, s.root).result()
            step("voice")
            chron = s.ages.get("chronological", 0.0)
            for tl in TIMELINES:
                aged = gpu.submit(models.age, photo, chron, s.ages[tl], s.path(f"{tl}_face.png")).result(); step(f"aging_{tl}")
                base = gpu.submit(models.animate, aged, driving, IDLE_SECONDS, s.path(f"{tl}_base.mp4"), s.profile(tl)).result(); step(f"motion_{tl}")
                idle = None
                if idle_life_on() and hasattr(models, "animate_track"):
                    try:
                        idle = render_idle_loop(s, tl, aged)
                    except Exception as e:     # noqa: BLE001 - setup never fails because of idle life (RR-2.6)
                        _note("idle-life", e)
                if idle is None:
                    idle = gpu.submit(models.composite, base, None, s.path(f"{tl}_idle.mp4")).result()
                step(f"idle_{tl}")
                s.clips[tl] = {"idle": idle.name}
                s.cursor[tl] = 0.0
                for name, text, seconds in FILLERS:
                    if text is None:
                        clip = gpu.submit(models.silent_segment, idle, 0.0, seconds, s.path(f"{tl}_{name}.mp4")).result()
                    else:
                        clip = render_sentence(s, tl, text, name=f"{tl}_{name}")
                    s.clips[tl][name] = clip.name
                    step(f"fillers_{tl}")
                render_think_clips(s, tl, idle, gpu, models)
            prepare_lip_bases(s)
            check_cancel(s)
            s.stage, s.progress, s.done = "ready", 1.0, True
            build_ready_line(s)
            start_warmup(s)
        except Exception as e:     # noqa: BLE001 - the phone only needs the stage that failed
            s.error = f"{s.stage}: {type(e).__name__}"
            if isinstance(e, Cancelled) or gpu.cancelled_at(s.root) is not None:
                build_cancelled_line(s)
        finally:
            # Raw uploads are not needed once rendered.
            for p in (photo, driving, sample):
                p.unlink(missing_ok=True)

    @app.post("/setup", dependencies=[Depends(auth)])
    def setup(
        photo: UploadFile = File(...),
        consent_clip: UploadFile = File(...),
        # Optional in v2: when missing, the voice is taken from the script video's sound.
        voice_sample: UploadFile | None = File(default=None),
        chronological: float = Form(...),
        as_is: float = Form(...),
        fixed: float = Form(...),
        # The footage recorded while the voice script is read drives the motion (FSV2-4). The old
        # 10 s calibration clip is only a fallback when it is missing.
        script_video: UploadFile | None = File(default=None),
        driving_video: UploadFile | None = File(default=None),
        # Which timeline is the declining self ("as_is" or "fixed").
        declining: str = Form(default="as_is"),
    ) -> dict:
        for v in (chronological, as_is, fixed):
            if not (10.0 <= v <= 110.0):
                raise HTTPException(status_code=400, detail="ages must be 10 to 110")
        if declining not in TIMELINES:
            raise HTTPException(status_code=400, detail="unknown declining timeline")
        footage = script_video or driving_video
        if footage is None:
            raise HTTPException(status_code=400, detail="script_video is required")
        s = store.create()
        # Never de-age (FSV2-8.5): a future is never younger than the person is now.
        s.ages = {"chronological": chronological, "as_is": max(as_is, chronological), "fixed": max(fixed, chronological)}
        s.declining = declining
        p = save_upload(photo, s.path("upload_photo.jpg"))
        # Safety (FSV2-8.5): refuse a face that looks under 18. Skipped (and said so in /health) when the
        # lab has no age estimator.
        est = getattr(models, "estimate_age", None)
        if est is not None:
            try:
                looks_age = gpu.submit(est, p).result()
            except Exception:      # noqa: BLE001 - an estimator failure must not leak details
                looks_age = None
            if looks_age is not None and looks_age < MIN_AGE:
                store.wipe(s.id)
                raise HTTPException(status_code=422, detail="under_18")
        d = save_upload(footage, s.path("upload_driving.mp4"))
        if voice_sample is not None:
            v = save_upload(voice_sample, s.path("upload_voice.wav"))
        else:
            extract = getattr(models, "extract_audio", None)
            if extract is None:
                store.wipe(s.id)
                raise HTTPException(status_code=400, detail="voice_sample is required")
            v = extract(d, s.path("upload_voice.wav"))
        # The consent clip is kept with the session (and wiped with it) as the record of agreement.
        save_upload(consent_clip, s.path("consent.wav"))
        start_build(s)
        setup_pool.submit(run_setup, s, p, d, v)
        return {"session_id": s.id, "status_url": f"/setup/{s.id}"}

    @app.get("/setup/{sid}", dependencies=[Depends(auth)])
    def setup_status(sid: str) -> dict:
        s = session_or_404(sid)
        s.polled(time.time())
        clips = {tl: {k: url(s, f) for k, f in c.items()} for tl, c in s.clips.items()} if s.done else {}
        return {"session_id": s.id, "stage": s.stage, "progress": round(s.progress, 3), "done": s.done, "error": s.error, "clips": clips}

    # ------------------------------------------------------------------ phone cache (spec lab-call-phone-cache)

    # Fillers whose voice is cached as a raw take (silent fillers need no take).
    TAKE_FILLERS = [(n, t) for n, t, _ in FILLERS if t is not None]
    MAGIC = {".png": (0, b"\x89PNG\r\n\x1a\n"), ".jpg": (0, b"\xff\xd8\xff"), ".mp4": (4, b"ftyp"), ".wav": (0, b"RIFF"), ".safetensors": (8, b"{")}

    def bucket_of(age: float) -> int:
        """PC-4: the looks age rounded down to an even number (81 -> 80, 82 -> 82)."""
        return int(age // 2) * 2

    def take_path(s: Session, tl: str, name: str) -> Path:
        return s.path(f"{tl}_take_{name}.wav")

    def cache_items(s: Session) -> dict[str, Path]:
        """Every cacheable item of the session by its phone name (what /build can hand back)."""
        items = {"voice_conds": s.path("voice_conds.safetensors")}
        for tl in TIMELINES:
            b = s.buckets.get(tl)
            items[f"{tl}/{b}/face"] = s.path(f"{tl}_face.png")
            items[f"{tl}/{b}/idle"] = s.path(f"{tl}_idle.mp4")
            for n, _ in TAKE_FILLERS:
                items[f"{tl}/{b}/take_{n}"] = take_path(s, tl, n)
        return items

    def cache_missing(s: Session) -> list[str]:
        out = [] if s.voice is not None else ["voice_conds"]
        return out + [k for k, p in cache_items(s).items() if k != "voice_conds" and not p.exists()]

    def save_checked(f: UploadFile, dest: Path) -> Path:
        """PC-6: an allowed type (by the destination's name), under the size cap, and the right file signature."""
        try:
            archive.safe_name(dest.name)
        except archive.UnsafeFile as e:
            raise HTTPException(status_code=400, detail=str(e)) from e
        save_upload(f, dest)
        off, sig = MAGIC.get(dest.suffix.lower(), (0, b""))
        with dest.open("rb") as h:
            head = h.read(off + len(sig))
        if sig and head[off:off + len(sig)] != sig:
            dest.unlink(missing_ok=True)
            raise HTTPException(status_code=400, detail=f"{dest.suffix} file is not what it says")
        return dest

    def load_voice_conds(s: Session, p: Path) -> None:
        loader = getattr(models, "load_voice_conds", None)
        s.voice = gpu.submit(loader, p).result() if loader is not None else p

    def check_ages(*ages: float) -> None:
        for v in ages:
            if not (10.0 <= v <= 110.0):
                raise HTTPException(status_code=400, detail="ages must be 10 to 110")

    @app.post("/session/open", dependencies=[Depends(auth)])
    def session_open(
        consent_clip: UploadFile = File(...),
        voice_conds: UploadFile | None = File(default=None),
        chronological: float = Form(...),
        as_is: float = Form(...),
        fixed: float = Form(...),
        declining: str = Form(default="as_is"),
    ) -> dict:
        """PC-6: a session from the phone's cache. The consent clip is kept with the session only, and its record (hash,
        time) is what the lab relies on; voice_conds is loaded once."""
        check_ages(chronological, as_is, fixed)
        if declining not in TIMELINES:
            raise HTTPException(status_code=400, detail="unknown declining timeline")
        s = store.create()
        s.cached = True
        s.ages = {"chronological": chronological, "as_is": max(as_is, chronological), "fixed": max(fixed, chronological)}
        s.declining = declining
        s.buckets = {tl: bucket_of(s.ages[tl]) for tl in TIMELINES}
        try:
            c = save_checked(consent_clip, s.path("consent.wav"))
            s.consent = {"sha256": hashlib.sha256(c.read_bytes()).hexdigest(), "received": time.time()}
            if voice_conds is not None:
                load_voice_conds(s, save_checked(voice_conds, s.path("voice_conds.safetensors")))
        except Exception:
            store.wipe(s.id)
            raise
        print(f"[cache] {s.id[:6]} opened, voice_conds {'yes' if s.voice is not None else 'no'}, buckets {s.buckets}", flush=True)
        return {"session_id": s.id, "versions": cache_versions(), "buckets": s.buckets, "missing": cache_missing(s)}

    @app.post("/session/bucket", dependencies=[Depends(auth)])
    def session_bucket(
        session_id: str = Form(...),
        timeline: str = Form(...),
        bucket: int = Form(...),
        face: UploadFile | None = File(default=None),
        idle: UploadFile | None = File(default=None),
        takes: list[UploadFile] = File(default=[]),
        clips: list[UploadFile] = File(default=[]),
        filler_age: float | None = Form(default=None),
    ) -> dict:
        """PC-6: one bucket set per request (a failed one is retried alone); loaded into the session once."""
        s = session_or_404(session_id)
        if timeline not in TIMELINES:
            raise HTTPException(status_code=400, detail="unknown timeline")
        if s.buckets.get(timeline) != bucket:
            raise HTTPException(status_code=409, detail="not this call's bucket")
        t0 = time.time()
        if face is not None:
            save_checked(face, s.path(f"{timeline}_face.png"))
        if idle is not None:
            save_checked(idle, s.path(f"{timeline}_idle.mp4"))
        names = {n for n, _ in TAKE_FILLERS}
        for t in takes:
            try:
                n = Path(archive.safe_name(t.filename or "")).stem.removeprefix("take_")
            except archive.UnsafeFile as e:
                raise HTTPException(status_code=400, detail=str(e)) from e
            if n not in names:
                raise HTTPException(status_code=400, detail="unknown filler take")
            save_checked(t, take_path(s, timeline, n))
        # PC-9.1: a filler clip rendered ahead of the call, used as is. A voiced clip carries the exact looks age it was
        # aged with and is refused for any other age; the silent nod uses only the idle clip, so it carries no age.
        for c in clips:
            try:
                n = Path(archive.safe_name(c.filename or "")).stem.removeprefix("filler_clip_")
            except archive.UnsafeFile as e:
                raise HTTPException(status_code=400, detail=str(e)) from e
            spec = {fn: ft for fn, ft, _ in FILLERS}
            if n not in spec:
                raise HTTPException(status_code=400, detail="unknown filler clip")
            if spec[n] is not None and (filler_age is None or round(filler_age, 1) != round(s.ages[timeline], 1)):
                raise HTTPException(status_code=409, detail="a filler clip is for another age")
            save_checked(c, s.path(f"{timeline}_{n}.mp4"))
            print(f"[cache] {s.id[:6]} {timeline} filler clip {n} reused", flush=True)
        print(f"[cache] {s.id[:6]} {timeline} bucket {bucket} loaded in {time.time() - t0:.1f} s", flush=True)
        return {"missing": cache_missing(s)}

    def run_build(s: Session, photo: Path | None, sample: Path | None, footage: Path | None) -> None:
        """PC-6: builds only what is missing, then renders this call's fillers from the raw takes with the exact age."""
        t0 = time.time()
        try:
            check_cancel(s)
            need = cache_missing(s)
            steps = len(need) + len(TIMELINES) * len(FILLERS) + 1
            done = 0

            def step(stage: str) -> None:
                nonlocal done
                done += 1
                s.stage, s.progress = stage, min(0.99, done / steps)

            if "voice_conds" in need:
                s.stage = "voice"
                s.voice = gpu.submit(models.voice, sample, s.root).result()
                saver = getattr(models, "save_voice_conds", None)
                if saver is not None:
                    gpu.submit(saver, s.voice, s.path("voice_conds.safetensors")).result()
                step("voice")
            chron = s.ages.get("chronological", 0.0)
            for tl in TIMELINES:
                b = s.buckets[tl]
                tb = time.time()
                face = s.path(f"{tl}_face.png")
                if not face.exists():
                    s.stage = f"aging_{tl}"
                    gpu.submit(models.age, photo, chron, max(float(b), chron), face).result(); step(f"aging_{tl}")
                idle = s.path(f"{tl}_idle.mp4")
                if not idle.exists():
                    s.stage = f"idle_{tl}"
                    if idle_life_on() and hasattr(models, "animate_track"):
                        render_idle_loop(s, tl, face, age=float(b))
                    elif footage is not None:
                        base = gpu.submit(models.animate, face, footage, IDLE_SECONDS, s.path(f"{tl}_base.mp4"), s.profile(tl)).result()
                        gpu.submit(models.composite, base, None, idle).result()
                    else:
                        raise RuntimeError("the idle loop needs IDLE_LIFE on, or the script video")
                    step(f"idle_{tl}")
                for n, text in TAKE_FILLERS:
                    take = take_path(s, tl, n)
                    if not take.exists():
                        s.stage = f"take_{tl}"
                        gpu.submit(models.tts, text, s.voice, "healthy", take).result(); step(f"take_{tl}")
                print(f"[cache] {s.id[:6]} bucket {tl}/{b} build {time.time() - tb:.1f} s", flush=True)
            print(f"[cache] {s.id[:6]} built {len(need)} items in {time.time() - t0:.1f} s", flush=True)
            # Fillers use the exact age (PC-3); a clip sent from the phone's cache for this exact age is used as is.
            for tl in TIMELINES:
                idle = s.path(f"{tl}_idle.mp4")
                s.clips[tl] = {"idle": idle.name}
                s.cursor[tl] = 0.0
                for name, text, seconds in FILLERS:
                    s.stage = f"fillers_{tl}"
                    out = s.path(f"{tl}_{name}.mp4")
                    tf = time.time()
                    reused = out.exists()          # PC-9.1: a clip the phone sent from its cache is used as is
                    if reused:
                        clip = out
                    elif text is None:
                        clip = gpu.submit(models.silent_segment, idle, 0.0, seconds, out).result()
                    else:
                        clip = render_sentence(s, tl, text, name=f"{tl}_{name}", raw_take=take_path(s, tl, name))
                    print(f"[cache] {s.id[:6]} filler {tl} {name} {'reused' if reused else f'rendered in {time.time() - tf:.1f} s'}", flush=True)
                    s.clips[tl][name] = clip.name
                    step(f"fillers_{tl}")
                render_think_clips(s, tl, idle, gpu, models)
            prepare_lip_bases(s)
            check_cancel(s)
            s.stage, s.progress, s.done = "ready", 1.0, True
            build_ready_line(s)
            start_warmup(s)
            print(f"[cache] {s.id[:6]} ready in {time.time() - t0:.1f} s", flush=True)
        except Exception as e:     # noqa: BLE001 - the phone only needs the stage that failed
            s.error = f"{s.stage}: {type(e).__name__}"
            if isinstance(e, Cancelled) or gpu.cancelled_at(s.root) is not None:
                build_cancelled_line(s)
            else:
                traceback.print_exc()
        finally:
            for p in (photo, sample, footage):
                if p is not None:
                    p.unlink(missing_ok=True)

    @app.post("/build", dependencies=[Depends(auth)])
    def build(
        session_id: str = Form(...),
        photo: UploadFile | None = File(default=None),
        script_video: UploadFile | None = File(default=None),
        voice_sample: UploadFile | None = File(default=None),
    ) -> dict:
        """PC-6: the recording comes only when voice_conds or a face is missing; the under-18 check runs on every face
        build. Progress and the result: GET /build/{id} (same as /setup/{id}, plus the built items)."""
        s = session_or_404(session_id)
        need = cache_missing(s)
        needs_face = any(k.endswith("/face") for k in need)
        p = save_checked(photo, s.path("upload_photo.png" if (photo.filename or "").lower().endswith(".png") else "upload_photo.jpg")) \
            if photo is not None and needs_face else None
        if needs_face and p is None:
            raise HTTPException(status_code=400, detail="photo needed to age the face")
        if p is not None:
            est = getattr(models, "estimate_age", None)
            if est is not None:
                try:
                    looks_age = gpu.submit(est, p).result()
                except Exception:      # noqa: BLE001 - an estimator failure must not leak details
                    looks_age = None
                if looks_age is not None and looks_age < MIN_AGE:
                    store.wipe(s.id)
                    raise HTTPException(status_code=422, detail="under_18")
        footage = save_checked(script_video, s.path("upload_driving.mp4")) if script_video is not None else None
        sample = None
        if "voice_conds" in need:
            if voice_sample is not None:
                sample = save_checked(voice_sample, s.path("upload_voice.wav"))
            elif footage is not None and hasattr(models, "extract_audio"):
                sample = models.extract_audio(footage, s.path("upload_voice.wav"))
            else:
                raise HTTPException(status_code=400, detail="the recording is needed to build voice_conds")
        s.done, s.error, s.stage, s.progress = False, None, "queued", 0.0
        start_build(s)
        setup_pool.submit(run_build, s, p, sample, footage)
        return {"session_id": s.id, "status_url": f"/build/{s.id}", "missing": need}

    @app.get("/build/{sid}", dependencies=[Depends(auth)])
    def build_status(sid: str) -> dict:
        st = setup_status(sid)
        s = session_or_404(sid)
        st["items"] = {k: url(s, p.name) for k, p in {**cache_items(s), **filler_clip_items(s)}.items() if p.exists()} if s.done else {}
        return st

    def filler_clip_items(s: Session) -> dict[str, Path]:
        """PC-9.1: the rendered filler clips by phone name. A voiced clip is keyed to the exact looks age it was aged with,
        the silent nod (idle clip only, no voice) to the bucket alone."""
        out: dict[str, Path] = {}
        for tl in TIMELINES:
            b, age = s.buckets.get(tl), s.ages.get(tl)
            for name, text, _ in FILLERS:
                key = f"{tl}/{b}/{name}" if text is None else f"{tl}/{b}/{name}@{age:.1f}"
                out[key] = s.path(f"{tl}_{name}.mp4")
        return out

    @app.post("/session/close", dependencies=[Depends(auth)])
    def session_close(session_id: str = Form(...)) -> dict:
        """PC-6: everything of the session, the consent clip included, is deleted now."""
        return {"deleted": store.wipe(session_id)}

    # ------------------------------------------------------------------ speak

    def render_with_life(s: Session, tl: str, text: str, key: str, wav: Path, out: Path, progress: dict | None = None, tag: str = "") -> Path:
        """RR-2.3: this line's own motion (blinks off its stress peaks, nods on them, brows on a question), then MuseTalk
        lip-syncs it from frame 0, then the composite with breathing."""
        import aged_voice, life
        x, sr = aged_voice.read_wav(wav)
        st = aged_voice.strength(s.ages[tl], s.ages.get("chronological", s.ages[tl]))
        question = text.rstrip(" \"'\u201d\u2019)").endswith("?")
        tr = life.track(models.duration(wav) + 0.12, life.FPS, _seed(key), st, peaks=life.energy_peaks(x, sr), question=question)
        mark(progress, "motion", tag)
        moving = gpu.submit(models.animate_track, s.path(f"{tl}_face.png"), tr, s.path(f"life_{key}.mp4")).result()
        mark(progress, "lipsync", tag)
        person = gpu.submit(models.lipsync, moving, 0.0, wav, s.path(f"lip_{key}.mp4")).result()
        mark(progress, "composite", tag)
        clip = gpu.submit(composite_with, person, wav, out, tr.breath).result()
        moving.unlink(missing_ok=True)
        person.unlink(missing_ok=True)
        return clip

    # ------------------------------------------------------------------ warm-up (spec lab-call-speed SP-3)

    WARMUP_TEXT = "Hm."
    warm: dict = {"state": "pending", "seconds": None, "error": None}
    warm_lock = threading.Lock()

    def warm_up(s: Session) -> None:
        """One dummy line through the whole pipeline (voice, aged voice, motion, lip sync, composite) on [s]'s face, once per
        server process, so the first real line does not pay CUDA setup, cuDNN tuning or first-use loading. Gives way to a real
        request (the render lock is taken only if free), never fails a setup, leaves no file and does not move the idle cursor."""
        with warm_lock:
            if warm["state"] != "pending":
                return
            warm["state"] = "running"
        tl = TIMELINES[0]
        if not s.render_lock.acquire(blocking=False):
            with warm_lock:
                warm["state"] = "pending"            # a real request is rendering: warm up after the next session instead
            return
        cursor = dict(s.cursor)
        key = clip_key(s.id, tl, WARMUP_TEXT)
        t0 = time.time()
        timer = timing.StageTimer()
        # Fix 3 Dec: the warm-up held the render lock for minutes (line plus batch probe) and a call line waited 105 s with
        # "no stage ran". Now it is a background render like the others: a call line stops it at its next stage.
        ev = threading.Event()
        with calls_lock:
            bg_cancels.add(ev)
        locked = True
        try:
            with timing.active(timer):
                render_sentence(s, tl, WARMUP_TEXT, "warmup", {"stage": "queued", "t": time.time(), "cancel": ev}, f"{s.id[:6]} warmup")
            secs = round(time.time() - t0, 2)
            s.render_lock.release(); locked = False          # the probe needs no session lock
            # Task 5: the batch sizes that fit this GPU, probed now that the line has shown the real tensor shapes. Skipped when a
            # call is on (the starting sizes stay; it runs after the next setup).
            batches = None
            if hasattr(models, "probe_batches") and os.environ.get("LAB_BATCH_PROBE", "0") == "1" and not call_busy(s):
                try:
                    batches = gpu.submit(models.probe_batches).result()
                    print(f"[batch] {json.dumps(batches)}", flush=True)
                except Exception as e:      # noqa: BLE001 - the starting sizes stay
                    batches = {"error": type(e).__name__}
                    print(f"[batch] probe failed: {type(e).__name__}", flush=True)
            with warm_lock:
                warm.update(state="done", seconds=secs, error=None, batches=batches)
            print(f"[warmup] {s.id[:6]} one dummy line in {secs} s; substages {json.dumps(timer.snapshot()['sub'])}", flush=True)
        except SpeakCancelled:
            with warm_lock:
                warm["state"] = "pending"                    # a call came first: warm up after the next setup instead
            print(f"[warmup] {s.id[:6]} gave way to a call line after {time.time() - t0:.1f} s", flush=True)
        except Exception as e:      # noqa: BLE001 - a warm-up problem must never break a call
            traceback.print_exc()
            with warm_lock:
                warm.update(state="failed", error=type(e).__name__)
            print(f"[warmup] {s.id[:6]} failed: {type(e).__name__}", flush=True)
        finally:
            with calls_lock:
                bg_cancels.discard(ev)
            s.cursor.update(cursor)
            if locked:
                s.render_lock.release()
            for p in s.root.glob("*"):
                if p.name.startswith("warmup") or key in p.name:
                    p.unlink(missing_ok=True)

    def start_warmup(s: Session) -> None:
        # Fix 3 Dec (Colab log oZvcIw): the warm-up runs right after setup, which is exactly when the user calls. Its voice once ran
        # away to 21 s (527 frames, a 79 s motion stage that cannot stop half way) and the first call line waited 140 s. It saves
        # about 10 s on the first line, so it is off unless LAB_WARMUP=1.
        if os.environ.get("LAB_WARMUP", "0") != "1":
            return
        threading.Thread(target=warm_up, args=(s,), daemon=True, name="warmup").start()

    def make_voice(s: Session, tl: str, text: str, key: str, progress: dict | None, tag: str, raw_take: Path | None, lane) -> Path:
        """The sentence's voice: Chatterbox on [lane] (the GPU lane, or the separate voice lane of spec lab-call-speed SP-6), then the
        aged voice on the CPU at the exact looks age. Exactly what render_sentence always did for the voice; returns the WAV."""
        wav = s.path(f"tts_{key}.wav")
        if age_voice_on() and hasattr(models, "age_voice"):
            # RR-1.5: the aged voice replaces the old per-profile shift, so TTS gives the unshifted voice.
            if raw_take is not None:
                raw = s.path(f"tts_{key}_raw.wav"); shutil.copyfile(raw_take, raw)
            else:
                raw = lane.submit(models.tts, text, s.voice, "healthy", s.path(f"tts_{key}_raw.wav")).result()
            mark(progress, "age_voice", tag)
            try:
                # PC-5: on the CPU pool, so the GPU is free for other work meanwhile. Always the exact looks age.
                info = cpu.submit(models.age_voice, raw, wav, s.ages[tl], s.ages.get("chronological", s.ages[tl]), _seed(key)).result()
                update_meta(s, "age_voice", tl, info)
            except Exception as e:     # noqa: BLE001 - the old shift keeps the call working
                _note("age-voice", e)
                voice_mod.shift(raw, s.profile(tl), wav)
        elif raw_take is not None:
            voice_mod.shift(raw_take, s.profile(tl), wav)
        else:
            wav = lane.submit(models.tts, text, s.voice, s.profile(tl), wav).result()
        return wav

    # Spec lab-call-speed SP-6: while sentence N is in motion, lip sync and composite, sentence N+1's voice is made on its own lane.
    # Only the voice overlaps: the one GPU lane still runs motion, lip sync and composite one after another, so two lip syncs never run at once.
    gpu_voice = timing.CtxPool(max_workers=1, thread_name_prefix="voice")
    voice_pool = timing.CtxPool(max_workers=1, thread_name_prefix="voiceahead")
    OVERLAP_VRAM_FLOOR = 2.5e9

    def overlap_ok() -> bool:
        """The overlap flag is on and there is room: at least [OVERLAP_VRAM_FLOOR] bytes free (when the models can say)."""
        if not flags.get("overlap"):
            return False
        free = getattr(models, "free_vram_bytes", None)
        try:
            return free is None or free() >= OVERLAP_VRAM_FLOOR
        except Exception:      # noqa: BLE001 - cannot tell: do not overlap
            return False

    def start_voice_ahead(s: Session, tl: str, text: str, tag: str) -> None:
        key = clip_key(s.id, tl, text)
        if key in s.voice_jobs or s.path(f"tts_{key}.wav").exists() or s.path(f"say_{key}.mp4").exists():
            return
        print(f"[speak] {tag} voice ahead (overlap)", flush=True)
        s.voice_jobs[key] = voice_pool.submit(make_voice, s, tl, text, key, None, tag, None, gpu_voice)

    def render_sentence(s: Session, tl: str, text: str, name: str | None = None, progress: dict | None = None, tag: str = "",
                        raw_take: Path | None = None) -> Path:
        """TTS, lip sync on the next idle segment, composite. Cached by session, timeline and text. [raw_take]: a filler's
        cached un-aged voice take (spec lab-call-phone-cache PC-3): used instead of TTS, then aged with the exact age."""
        key = clip_key(s.id, tl, text)
        out = s.path(f"{name or 'say_' + key}.mp4")
        if out.exists():
            return out
        wav = s.path(f"tts_{key}.wav")
        # Spec lab-call-speed SP-6: this sentence's voice may already have been made while the sentence before it was in motion and lip sync.
        ahead = s.voice_jobs.pop(key, None)
        mark(progress, "tts", tag)
        voice_ready = False
        if ahead is not None:
            try:
                ahead.result()
                voice_ready = wav.exists()
            except Exception as e:     # noqa: BLE001 - made here instead, the normal way
                _note("voice-ahead", e)
        if not voice_ready:
            wav = make_voice(s, tl, text, key, progress, tag, raw_take, gpu)
        timing.mark("first_audio")        # SP-1: the voice (TTS and aged voice) is ready
        # User decision 3 Dec (flag idle_lipsync, default on): lip sync over the future's generated idle loop instead of a new
        # word-timed LivePortrait motion per sentence. Saves the motion stage (13-16 s of 33-42 s on a T4); the head keeps its idle
        # life (blinks, small head moves), not motion timed to the words. Off = the word-timed path below, as before.
        if flags.get("idle_lipsync"):
            try:
                base = lip_base(s, tl)
                if base is not None:
                    with s.lock:
                        start = s.cursor.get(tl, 0.0)
                        s.cursor[tl] = (start + models.duration(wav)) % IDLE_LOOP_S
                    mark(progress, "lipsync", tag)
                    if flags.get("frame_queue") and hasattr(models, "lipsync_pack"):
                        # Tasks 17-18: no intermediate video; the frames go to the compositor in memory (overlapped when the flag is on).
                        cancel = (progress or {}).get("cancel")

                        def stop_check() -> None:
                            if cancel is not None and cancel.is_set():
                                raise SpeakCancelled()
                        try:
                            return gpu.submit(models.lipsync_pack, base, start, wav, out, stop_check).result()
                        except SpeakCancelled:
                            raise
                        except Exception as e:     # noqa: BLE001 - the two-step path just below
                            _note("frame-queue", e)
                            print(f"[fallback] {tag} frame queue failed ({type(e).__name__}): video path instead", flush=True)
                    person = gpu.submit(models.lipsync, base, start, wav, s.path(f"lip_{key}.mp4")).result()
                    mark(progress, "composite", tag)
                    clip = gpu.submit(models.composite, person, wav, out).result()
                    person.unlink(missing_ok=True)
                    return clip
            except SpeakCancelled:
                raise
            except Exception as e:     # noqa: BLE001 - the word-timed path below
                traceback.print_exc()
                _note("idle-lipsync", e)
                print(f"[fallback] {tag} idle lip sync failed ({type(e).__name__}): word-timed motion instead", flush=True)
        if idle_life_on() and hasattr(models, "animate_track"):
            try:
                return render_with_life(s, tl, text, key, wav, out, progress, tag)
            except Exception as e:     # noqa: BLE001 - the old base + cursor path below (RR-2.6)
                traceback.print_exc()
                _note("idle-life", e)
                print(f"[fallback] {tag} {(progress or {}).get('stage', 'motion')}: footage-driven motion, reason {type(e).__name__}: {str(e)[:120]}", flush=True)
        with s.lock:
            start = s.cursor.get(tl, 0.0)
            s.cursor[tl] = (start + models.duration(wav)) % IDLE_SECONDS
        mark(progress, "lipsync", tag)
        person = gpu.submit(models.lipsync, s.path(f"{tl}_base.mp4"), start, wav, s.path(f"lip_{key}.mp4")).result()
        mark(progress, "composite", tag)
        clip = gpu.submit(models.composite, person, wav, out).result()
        person.unlink(missing_ok=True)
        return clip

    def render_or_fallback(s: Session, tl: str, text: str, progress: dict | None = None, tag: str = "") -> tuple[Path | None, bool]:
        """(clip, lipsynced). After the timeout: the voice over the idle loop, else nothing. A failure in a stage is
        raised to the caller (LS-3: never silent)."""
        key = clip_key(s.id, tl, text)
        cached = s.path(f"say_{key}.mp4")
        if cached.exists():
            return cached, True
        fut = timing.CtxPool(max_workers=1).submit(render_sentence, s, tl, text, None, progress, tag)
        cancel = (progress or {}).get("cancel")
        deadline = time.time() + sentence_timeout
        while True:
            try:
                return fut.result(timeout=0.5), True
            except cf.TimeoutError:
                # NA-1: wait in short slices, so a cancel is seen at once and the voice-over fallback never runs for it.
                if cancel is not None and cancel.is_set():
                    raise SpeakCancelled()
                if time.time() < deadline:
                    continue
            wav = s.path(f"tts_{key}.wav")
            print(f"[fallback] {tag} {(progress or {}).get('stage', 'unknown')}: voice over the idle loop, reason no clip after {sentence_timeout:.0f} s"
                  + ("" if wav.exists() else " and no voice yet"), flush=True)
            if wav.exists():
                out = s.path(f"voice_{key}.mp4")
                return models.voice_only(s.path(f"{tl}_idle.mp4"), s.cursor.get(tl, 0.0) % IDLE_LOOP_S, wav, out), False
            return None, False

    # One user per lab: a call in any session holds back background renders in every session (the phone's background build
    # opens a session of its own next to the call's).
    calls = {"running": 0, "last": 0.0}
    calls_lock = threading.Lock()
    bg_cancels: set = set()

    def call_busy(s: Session) -> bool:
        """A call line is being made anywhere on this lab, or one ended less than BG_QUIET_S ago (the next turn is likely close)."""
        with calls_lock:
            return calls["running"] > 0 or time.time() - calls["last"] < BG_QUIET_S

    def call_started() -> None:
        with calls_lock:
            calls["running"] += 1
            calls["last"] = time.time()
            for ev in list(bg_cancels):         # a background render in progress stops at its next stage
                ev.set()

    def call_ended() -> None:
        with calls_lock:
            calls["running"] = max(0, calls["running"] - 1)
            calls["last"] = time.time()

    def background_render(s: Session, tl: str, text: str, tag: str = "") -> tuple[Path | None, bool]:
        """A /prerender sentence that never holds up a call: it waits while the call is busy, renders under the session's render
        lock, and stops at its next stage when a /speak arrives (then waits and starts again).
        Spec lab-call-speed task 13: waiting (for a call, or for the render lock) counts against one BG_DEADLINE_S clock and never
        uses up a try. Only a real give-way to a call line counts as one of BG_TRIES. It also stops at once when the session is
        wiped (closed, idle, deleted). The log line says which of the three ended it."""
        deadline = time.monotonic() + BG_DEADLINE_S
        gave_way = 0
        while gave_way < BG_TRIES:
            if not s.root.exists():
                print(f"[prerender] {tag}: stopped, the session was closed or expired", flush=True)
                return None, False
            if time.monotonic() >= deadline:
                print(f"[prerender] {tag}: gave up after {BG_DEADLINE_S:.0f} s of waiting ({gave_way} give-ways to a call)", flush=True)
                return None, False
            if call_busy(s):
                time.sleep(0.5)
                continue
            if not s.render_lock.acquire(timeout=0.5):      # another render holds it: wait, no try used
                continue
            ev = threading.Event()
            with calls_lock:
                bg_cancels.add(ev)
            try:
                if call_busy(s):
                    continue
                return render_or_fallback(s, tl, text, {"stage": "queued", "t": time.time(), "cancel": ev}, tag)
            except SpeakCancelled:
                gave_way += 1
                print(f"[prerender] {tag}: gave way to a call line ({gave_way}/{BG_TRIES}), will start again", flush=True)
            finally:
                with calls_lock:
                    bg_cancels.discard(ev)
                s.render_lock.release()
        print(f"[prerender] {tag}: gave up after {BG_TRIES} give-ways to call lines", flush=True)
        return None, False

    def check_sentences(sentences: list[str]) -> list[str]:
        clean = [" ".join(x.split()) for x in sentences if x and x.strip()]
        if not clean or len(clean) > MAX_SENTENCES or any(len(x) > MAX_SENTENCE_CHARS for x in clean):
            raise HTTPException(status_code=400, detail=f"1 to {MAX_SENTENCES} sentences of up to {MAX_SENTENCE_CHARS} characters")
        return clean

    def run_speak_job(s: Session, job: SpeakJob, tl: str, sentences: list[str], tag0: str) -> None:
        """Spec lab-call-no-answer NA-1: one render at a time per session; stops between stages when [job] is cancelled.
        Same lines as before, appended to the job instead of yielded. One summary line at the end."""
        # One JSON line per sentence, in order, as soon as each is ready. Each carries the Whisper word times of its voice
        # (captions.json next to the clip), [] when Whisper is not installed.
        # LS-3: a sentence that fails says which stage broke ({stage, error}); the stream itself never breaks.
        # PC-5: the next line starts rendering as soon as this one is ready, while its captions are made and the
        # phone plays it. Same order, same sentences, same contract.
        t_job = time.time()
        timer = timing.StageTimer()                     # SP-1: this request's substage seconds
        timing.reset_vram_peak()
        scope = timing.active(timer)
        scope.__enter__()
        look = timing.CtxPool(max_workers=1, thread_name_prefix="ahead")
        progs = [{"stage": "queued", "t": time.time(), "cancel": job.cancel} for _ in sentences]
        totals: dict[str, float] = {}
        first_clip = first_lip = None

        def finish_stage(p: dict) -> None:
            secs = p.setdefault("secs", {})
            secs[p["stage"]] = secs.get(p["stage"], 0.0) + (time.time() - p["t"])
            for k, v in secs.items():
                totals[k] = totals.get(k, 0.0) + v
            p["secs"] = {}

        try:
            while not s.render_lock.acquire(timeout=0.5):       # a cancelled older request unwinds first
                if job.cancel.is_set():
                    raise SpeakCancelled()
            try:
                if job.cancel.is_set():
                    raise SpeakCancelled()
                for p in progs:
                    p["t"] = time.time()

                def render_k(k: int):
                    progs[k]["t"] = time.time()
                    return render_or_fallback(s, tl, sentences[k], progs[k], f"{tag0} #{k}")

                nxt = None
                for i, text in enumerate(sentences):
                    progress = progs[i]
                    tag = f"{tag0} #{i}"
                    t0 = time.time()
                    if i + 1 < len(sentences) and overlap_ok():          # SP-6: the next voice while this sentence is in motion and lip sync
                        start_voice_ahead(s, tl, sentences[i + 1], f"{tag0} #{i + 1}")
                    try:
                        clip, synced = nxt.result() if nxt is not None else render_k(i)
                    except Exception as e:     # noqa: BLE001 - reported to the phone as {stage, error}
                        nxt = look.submit(render_k, i + 1) if i + 1 < len(sentences) else None
                        err = stage_error(progress, e)
                        print(f"[speak] {tag} FAILED at {err['stage']}: {err['error']}", flush=True)
                        finish_stage(progress)
                        job.emit({"index": i, "text": text, "url": None, "lipsync": False, "words": [], "error": err})
                        continue
                    nxt = look.submit(render_k, i + 1) if i + 1 < len(sentences) else None
                    finish_stage(progress)
                    words: list = []
                    if clip:
                        key = clip_key(s.id, tl, text)
                        wav = s.path(f"tts_{key}.wav")
                        side = s.path(f"{clip.stem}.captions.json")
                        try:
                            if side.exists():
                                words = json.loads(side.read_text())
                            elif wav.exists():
                                words = captions.save(wav, side)
                        except Exception:      # noqa: BLE001 - captions are optional; the app estimates them
                            traceback.print_exc()
                            words = []
                        if first_clip is None:
                            first_clip = time.time() - t_job
                        if synced and first_lip is None:
                            first_lip = time.time() - t_job
                    print(f"[speak] {tag} ready in {time.time() - t0:.1f} s, clip {'yes' if clip else 'none'}, lipsync {synced}", flush=True)
                    line = {"index": i, "text": text, "url": url(s, clip.name) if clip else None, "lipsync": synced, "words": words}
                    if not clip:
                        line["error"] = {"stage": progress.get("stage", "unknown"), "error": "no clip before the sentence timeout"}
                    job.emit(line)
            finally:
                s.render_lock.release()
            job.emit({"done": True})
            job.state = "done"
        except SpeakCancelled:
            job.state = "cancelled"
        except Exception:      # noqa: BLE001 - never leave a reader waiting
            traceback.print_exc()
            job.state = "failed"
            job.emit({"done": True})
        finally:
            job.done = True
            call_ended()
            look.shutdown(wait=False, cancel_futures=True)
            order = ["queued", "tts", "age_voice", "motion", "lipsync", "composite"]
            parts = ", ".join(f"{k} {totals[k]:.1f} s" for k in order if totals.get(k, 0.0) >= 0.05)
            f = lambda v: "none" if v is None else f"{v:.1f} s"      # noqa: E731
            print(f"[speak] {tag0} summary: {parts or 'no stage ran'}; first clip {f(first_clip)}; first lip-synced {f(first_lip)}; "
                  f"{job.state}; total {time.time() - t_job:.1f} s", flush=True)
            # SP-1: the same numbers for the benchmark cell to read: wall seconds per stage (queue waiting included), the
            # compute seconds of each substage (nested names add up inside their parent), the first-time marks.
            snap = timer.snapshot()
            if first_clip is not None:
                snap["marks"]["clip_ready"] = round(first_clip, 3)
            report = {"state": job.state, "total": round(time.time() - t_job, 3), "stages": {k: round(v, 3) for k, v in totals.items() if v >= 0.005},
                      "sub": snap["sub"], "calls": snap["calls"], "marks": snap["marks"], "vram_peak_gb": timing.vram_peak_gb(), "flags": flags.snapshot(), "batches": warm.get("batches")}
            # Task 12: the time this request's GPU jobs waited for the one GPU worker, apart from their run time.
            mine = [w for w in list(GuardedPool.waits) if w[0] >= t_job - 1.0]
            report["gpu_wait"] = {"jobs": len(mine), "wait_total": round(sum(w[1] for w in mine), 3),
                                  "wait_max": round(max((w[1] for w in mine), default=0.0), 3),
                                  "run_total": round(sum(w[2] for w in mine), 3)}
            print(f"[speak] {tag0} timing {json.dumps(report)}", flush=True)
            recent_timings.append({"at": round(time.time(), 1), "tag": tag0, **report})
            scope.__exit__(None, None, None)

    @app.post("/speak", dependencies=[Depends(auth)])
    async def speak(req: SpeakRequest, request: Request) -> StreamingResponse:
        s = session_or_404(req.session_id)
        if req.timeline not in TIMELINES:
            raise HTTPException(status_code=400, detail="unknown timeline")
        if not s.done:
            raise HTTPException(status_code=409, detail="setup not finished")
        if req.request_id is not None and not REQUEST_ID.match(req.request_id):
            raise HTTPException(status_code=400, detail="bad request id")
        sentences = check_sentences(req.sentences)
        rid = req.request_id or secrets.token_hex(3)
        tag0 = f"{s.id[:6]} {rid} {req.timeline}"
        with s.lock:
            job = s.speaks.get(rid)
            if job is not None and job.cancel.is_set() and job.state != "done":
                job = None          # a cancelled request is rendered again under the same id (the phone's one retry)
            if job is None:
                # NA-1: a new request cancels the session's older ones (only the newest is spoken).
                for other in s.speaks.values():
                    if not other.done:
                        other.cancel.set()
                job = SpeakJob(rid)
                s.speaks[rid] = job
                call_started()
                for old in [k for k, j in s.speaks.items() if j.done and k != rid][:-8]:
                    s.speaks.pop(old, None)
                print(f"[speak] {tag0} {len(sentences)} sentences ({sum(len(x) for x in sentences)} chars)", flush=True)
                threading.Thread(target=run_speak_job, args=(s, job, req.timeline, sentences, tag0), daemon=True, name=f"speak-{rid}").start()
            else:
                print(f"[speak] {tag0} same request id: the existing job, no new render", flush=True)
            with job.lock:
                job.readers += 1

        async def stream():
            idx = 0
            try:
                while True:
                    with job.lock:
                        pending, finished = job.lines[idx:], job.done
                    for ln in pending:
                        yield ln
                    idx += len(pending)
                    if not pending:
                        if finished:
                            break
                        if await request.is_disconnected():
                            print(f"[speak] {tag0} the phone left", flush=True)
                            break
                        await asyncio.sleep(0.1)
            finally:
                job.leave()      # the last reader leaving before the job is done cancels it

        return StreamingResponse(stream(), media_type="application/x-ndjson")

    @app.post("/speak/cancel", dependencies=[Depends(auth)])
    def speak_cancel(req: CancelRequest) -> dict:
        """NA-1: stops one request (or all of the session's) between stages. Always 200, even when nothing was running."""
        s = session_or_404(req.session_id)
        n = 0
        with s.lock:
            for rid, j in s.speaks.items():
                if (req.request_id is None or rid == req.request_id) and not j.done:
                    j.cancel.set()
                    n += 1
        print(f"[speak] {s.id[:6]} cancel {req.request_id or 'all'}: {n} stopped", flush=True)
        return {"cancelled": n}

    # ------------------------------------------------------------------ prerender

    @app.post("/prerender", dependencies=[Depends(auth)])
    def prerender(req: PrerenderRequest) -> dict:
        s = session_or_404(req.session_id)
        if req.timeline not in TIMELINES or not s.done:
            raise HTTPException(status_code=400, detail="unknown timeline or setup not finished")
        items = [(it.key[:40], check_sentences(it.sentences)) for it in req.items[:8]]
        job = clip_key(s.id, req.timeline, "|".join(k for k, _ in items))
        with jobs_lock:
            prerender_jobs[job] = {"done": False, "items": {}, "synced": {}}

        def run() -> None:
            # `items[key]` lists the clips that exist (as before); `synced[key]` says, per sentence, whether it is a real lip-synced
            # clip: a voice-over-the-idle-loop fallback or a failure is False, so a caller that caches a day's clips can refuse it
            # (spec lab-call-speed task 8).
            for key, sentences in items:
                urls, ok = [], []
                for text in sentences:
                    try:
                        clip, synced = background_render(s, req.timeline, text, f"{s.id[:6]} prerender {key}")
                    except Exception as e:      # noqa: BLE001 - one line failing must not leave the job waiting for ever
                        print(f"[prerender] {s.id[:6]} {key} failed: {type(e).__name__}", flush=True)
                        clip, synced = None, False
                    if clip:
                        urls.append(url(s, clip.name))
                    ok.append(bool(clip) and bool(synced))
                prerender_jobs[job]["items"][key] = urls
                prerender_jobs[job]["synced"][key] = ok
            prerender_jobs[job]["done"] = True

        setup_pool.submit(run)
        return {"job": job, "status_url": f"/prerender/{job}"}

    @app.get("/prerender/{job}", dependencies=[Depends(auth)])
    def prerender_status(job: str) -> dict:
        with jobs_lock:
            j = prerender_jobs.get(job)
        if j is None:
            raise HTTPException(status_code=404, detail="no such job")
        return j

    # ------------------------------------------------------------------ clips and delete

    @app.get("/clips/{sid}/{name}", dependencies=[Depends(auth)])
    def clip(sid: str, name: str) -> FileResponse:
        s = session_or_404(sid)
        if not valid_clip_name(name):
            raise HTTPException(status_code=404, detail="no such clip")
        p = s.path(name)
        if not p.is_file():
            raise HTTPException(status_code=404, detail="no such clip")
        return FileResponse(p, media_type="video/mp4" if name.endswith(".mp4") else "application/octet-stream")

    # ------------------------------------------------------------------ status and wipe (FSV2-5, FSV2-8)

    @app.get("/status", dependencies=[Depends(auth)])
    def status(session_id: str) -> dict:
        """Honest progress for the loading screen: {stage, pct, ready}."""
        s = session_or_404(session_id)
        s.polled(time.time())
        return {"stage": status_stage(s), "pct": int(round(s.progress * 100)), "ready": sorted(s.clips) if s.done else []}

    @app.delete("/data", dependencies=[Depends(auth)])
    def delete_data() -> dict:
        """Wipes every session this lab holds (one user per lab)."""
        n = store.wipe_all()
        with jobs_lock:
            prerender_jobs.clear()
        return {"deleted": n if isinstance(n, int) else True}

    @app.delete("/session/{sid}", dependencies=[Depends(auth)])
    def delete(sid: str) -> JSONResponse:
        wiped = store.wipe(sid)
        return JSONResponse({"deleted": wiped}, status_code=200 if wiped else 404)

    @app.on_event("shutdown")
    def shutdown() -> None:
        store.wipe_all()
        gpu.shutdown(wait=False, cancel_futures=True)
        setup_pool.shutdown(wait=False, cancel_futures=True)

    atexit.register(store.wipe_all)

    # Hourly sweep, so idle sessions vanish after 2 hours even without requests.
    def sweeper() -> None:
        while True:
            threading.Event().wait(60)      # the 15 min idle wipe is checked every minute
            store.sweep()

    threading.Thread(target=sweeper, daemon=True, name="sweeper").start()
    return app


def main() -> None:
    """Colab entry: real models, token from the LAB_TOKEN environment variable, no access log."""
    import uvicorn
    from models_real import RealModels

    root = Path(os.environ.get("LAB_TMP", "/tmp/hauntspan"))
    shutil.rmtree(root, ignore_errors=True)
    app = create_app(RealModels.load(), SessionStore(root), os.environ["LAB_TOKEN"])
    uvicorn.run(app, host="127.0.0.1", port=int(os.environ.get("LAB_PORT", "8000")), log_level="warning", access_log=False)


if __name__ == "__main__":
    main()




