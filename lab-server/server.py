"""Hauntspan lab server (spec future-self-realistic FR-A).

FastAPI app that turns one photo, a 10 s selfie video and a voice sample into a talking, aged "future
you" in a haunted study. The heavy models are injected ([Models]), so tests run with fakes and the
Colab notebook passes the real GPU models from models_real.py.

Privacy: no logging of requests or bodies (uvicorn access log off, no prints of user data); every
upload and render sits in one session folder, wiped on DELETE, after 2 hours, and at shutdown.
"""
from __future__ import annotations

import atexit
import concurrent.futures as cf
import hmac
import json
import os
import shutil
import threading
from pathlib import Path
from typing import Iterator, Protocol

from fastapi import Depends, FastAPI, File, Form, Header, HTTPException, UploadFile
from fastapi.responses import FileResponse, JSONResponse, StreamingResponse
from pydantic import BaseModel, Field

from cache import TIMELINES, Session, SessionStore, clip_key, split_sentences, valid_clip_name

SENTENCE_TIMEOUT_S = 90.0
MAX_SENTENCES = 6
MAX_SENTENCE_CHARS = 400
MAX_UPLOAD_BYTES = 80 * 1024 * 1024
IDLE_SECONDS = 10.0

# Filler clips per timeline (FR-A.5): (name, text or None for a silent clip, seconds when silent).
FILLERS: list[tuple[str, str | None, float]] = [
    ("filler_remember", "Hmm... let me remember.", 0.0),
    ("filler_sigh", "Haaah...", 0.0),
    ("filler_nod", None, 2.0),
    ("filler_ah", "Ah.", 0.0),
]


MIN_AGE = 18.0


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
    gpu = cf.ThreadPoolExecutor(max_workers=1, thread_name_prefix="gpu")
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

    # ------------------------------------------------------------------ health

    @app.get("/health", dependencies=[Depends(auth)])
    def health() -> dict:
        return models.status()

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

    def run_setup(s: Session, photo: Path, driving: Path, sample: Path) -> None:
        try:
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
                idle = gpu.submit(models.composite, base, None, s.path(f"{tl}_idle.mp4")).result(); step(f"idle_{tl}")
                s.clips[tl] = {"idle": idle.name}
                s.cursor[tl] = 0.0
                for name, text, seconds in FILLERS:
                    if text is None:
                        clip = gpu.submit(models.silent_segment, idle, 0.0, seconds, s.path(f"{tl}_{name}.mp4")).result()
                    else:
                        clip = render_sentence(s, tl, text, name=f"{tl}_{name}")
                    s.clips[tl][name] = clip.name
                    step(f"fillers_{tl}")
            s.stage, s.progress, s.done = "ready", 1.0, True
        except Exception as e:     # noqa: BLE001 - the phone only needs the stage that failed
            s.error = f"{s.stage}: {type(e).__name__}"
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
        setup_pool.submit(run_setup, s, p, d, v)
        return {"session_id": s.id, "status_url": f"/setup/{s.id}"}

    @app.get("/setup/{sid}", dependencies=[Depends(auth)])
    def setup_status(sid: str) -> dict:
        s = session_or_404(sid)
        clips = {tl: {k: url(s, f) for k, f in c.items()} for tl, c in s.clips.items()} if s.done else {}
        return {"session_id": s.id, "stage": s.stage, "progress": round(s.progress, 3), "done": s.done, "error": s.error, "clips": clips}

    # ------------------------------------------------------------------ speak

    def render_sentence(s: Session, tl: str, text: str, name: str | None = None) -> Path:
        """TTS, lip sync on the next idle segment, composite. Cached by session, timeline and text."""
        key = clip_key(s.id, tl, text)
        out = s.path(f"{name or 'say_' + key}.mp4")
        if out.exists():
            return out
        wav = gpu.submit(models.tts, text, s.voice, s.profile(tl), s.path(f"tts_{key}.wav")).result()
        with s.lock:
            start = s.cursor.get(tl, 0.0)
            s.cursor[tl] = (start + models.duration(wav)) % IDLE_SECONDS
        person = gpu.submit(models.lipsync, s.path(f"{tl}_base.mp4"), start, wav, s.path(f"lip_{key}.mp4")).result()
        clip = gpu.submit(models.composite, person, wav, out).result()
        person.unlink(missing_ok=True)
        return clip

    def render_or_fallback(s: Session, tl: str, text: str) -> tuple[Path | None, bool]:
        """(clip, lipsynced). After the timeout: the voice over the idle loop, else nothing."""
        key = clip_key(s.id, tl, text)
        cached = s.path(f"say_{key}.mp4")
        if cached.exists():
            return cached, True
        fut = cf.ThreadPoolExecutor(max_workers=1).submit(render_sentence, s, tl, text)
        try:
            return fut.result(timeout=sentence_timeout), True
        except cf.TimeoutError:
            wav = s.path(f"tts_{key}.wav")
            if wav.exists():
                out = s.path(f"voice_{key}.mp4")
                return models.voice_only(s.path(f"{tl}_idle.mp4"), s.cursor.get(tl, 0.0), wav, out), False
            return None, False

    def check_sentences(sentences: list[str]) -> list[str]:
        clean = [" ".join(x.split()) for x in sentences if x and x.strip()]
        if not clean or len(clean) > MAX_SENTENCES or any(len(x) > MAX_SENTENCE_CHARS for x in clean):
            raise HTTPException(status_code=400, detail=f"1 to {MAX_SENTENCES} sentences of up to {MAX_SENTENCE_CHARS} characters")
        return clean

    @app.post("/speak", dependencies=[Depends(auth)])
    def speak(req: SpeakRequest) -> StreamingResponse:
        s = session_or_404(req.session_id)
        if req.timeline not in TIMELINES:
            raise HTTPException(status_code=400, detail="unknown timeline")
        if not s.done:
            raise HTTPException(status_code=409, detail="setup not finished")
        sentences = check_sentences(req.sentences)

        def lines() -> Iterator[bytes]:
            # One JSON line per sentence, in order, as soon as each is ready (chunked response).
            for i, text in enumerate(sentences):
                clip, synced = render_or_fallback(s, req.timeline, text)
                yield (json.dumps({"index": i, "text": text, "url": url(s, clip.name) if clip else None, "lipsync": synced}) + "\n").encode()
            yield (json.dumps({"done": True}) + "\n").encode()

        return StreamingResponse(lines(), media_type="application/x-ndjson")

    # ------------------------------------------------------------------ prerender

    @app.post("/prerender", dependencies=[Depends(auth)])
    def prerender(req: PrerenderRequest) -> dict:
        s = session_or_404(req.session_id)
        if req.timeline not in TIMELINES or not s.done:
            raise HTTPException(status_code=400, detail="unknown timeline or setup not finished")
        items = [(it.key[:40], check_sentences(it.sentences)) for it in req.items[:8]]
        job = clip_key(s.id, req.timeline, "|".join(k for k, _ in items))
        with jobs_lock:
            prerender_jobs[job] = {"done": False, "items": {}}

        def run() -> None:
            for key, sentences in items:
                urls = []
                for text in sentences:
                    clip, _ = render_or_fallback(s, req.timeline, text)
                    if clip:
                        urls.append(url(s, clip.name))
                prerender_jobs[job]["items"][key] = urls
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
            threading.Event().wait(600)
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
