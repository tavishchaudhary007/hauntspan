"""Lab server tests with fake models (spec future-self-realistic FR-D.1, FR-D.3). No GPU needed:
    pip install -r requirements-test.txt && pytest -q
"""
from __future__ import annotations

import json
import sys
import threading
import time
from pathlib import Path

import pytest
from fastapi.testclient import TestClient
from hypothesis import given, settings, strategies as st

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from cache import SessionStore, clip_key, normalize_text, split_sentences  # noqa: E402
from server import FILLERS, create_app  # noqa: E402

TOKEN = "test-lab-token-for-the-fake-lab"
AUTH = {"X-Lab-Token": TOKEN}
HEX = set("0123456789abcdef")


class FakeModels:
    """Writes tiny files instead of running models. [slow] makes lipsync hang (the timeout path)."""

    def __init__(self):
        self.slow = threading.Event()
        self.calls: list[str] = []

    def _w(self, out: Path, what: str) -> Path:
        self.calls.append(what)
        out.write_bytes(what.encode())
        return out

    def status(self):
        return {"ready": True, "gpu": "Fake T4"}

    def age(self, photo, chronological, target, out):
        return self._w(out, f"age:{target}")

    def voice(self, sample, session_dir):
        self.calls.append("voice")
        return {"embedding": sample.read_bytes()[:4]}

    def tts(self, text, voice, timeline, out):
        return self._w(out, f"tts:{timeline}:{text}")

    def animate(self, face, driving, seconds, out, profile="healthy"):
        return self._w(out, f"animate:{seconds}:{profile}")

    def lipsync(self, base, start_s, audio, out):
        if self.slow.is_set():
            time.sleep(1.0)
        return self._w(out, f"lip:{start_s:.2f}")

    def composite(self, person, audio, out):
        return self._w(out, f"comp:{person.name}")

    def voice_only(self, idle, start_s, audio, out):
        return self._w(out, "voice_only")

    def silent_segment(self, idle, start_s, seconds, out):
        return self._w(out, f"silent:{seconds}")

    def duration(self, media):
        return 2.5


@pytest.fixture()
def lab(tmp_path):
    models = FakeModels()
    store = SessionStore(tmp_path / "sessions")
    app = create_app(models, store, TOKEN, sentence_timeout=0.3)
    with TestClient(app) as c:
        yield c, models, store


def upload(c):
    files = {
        "photo": ("p.jpg", b"jpeg", "image/jpeg"),
        "script_video": ("d.mp4", b"mp4", "video/mp4"),
        "voice_sample": ("v.wav", b"RIFFwav", "audio/wav"),
        "consent_clip": ("c.wav", b"RIFFok", "audio/wav"),
    }
    data = {"chronological": "33", "as_is": "73", "fixed": "71"}
    return c.post("/setup", files=files, data=data, headers=AUTH)


def ready(c):
    sid = upload(c).json()["session_id"]
    for _ in range(300):
        s = c.get(f"/setup/{sid}", headers=AUTH).json()
        if s["done"] or s["error"]:
            return sid, s
        time.sleep(0.02)
    raise AssertionError("setup never finished")


# ---------------------------------------------------------------- auth

@pytest.mark.parametrize("headers", [{}, {"X-Lab-Token": "wrong"}, {"X-Lab-Token": ""}])
def test_every_endpoint_needs_the_lab_token(lab, headers):
    c, models, _ = lab
    sid = "x" * 24
    assert c.get("/health", headers=headers).status_code == 401
    assert c.post("/speak", json={"session_id": sid, "timeline": "as_is", "sentences": ["Hi."]}, headers=headers).status_code == 401
    assert c.post("/prerender", json={"session_id": sid, "timeline": "as_is", "items": []}, headers=headers).status_code == 401
    assert c.delete("/session/" + sid, headers=headers).status_code == 401
    assert c.get("/clips/" + sid + "/a.mp4", headers=headers).status_code == 401
    assert c.get("/setup/" + sid, headers=headers).status_code == 401
    files = {k: ("f", b"x") for k in ("photo", "script_video", "voice_sample", "consent_clip")}
    data = {"chronological": "33", "as_is": "70", "fixed": "69"}
    assert c.post("/setup", files=files, data=data, headers=headers).status_code == 401
    assert models.calls == []


def test_health_with_the_token(lab):
    c, _, _ = lab
    h = c.get("/health", headers=AUTH).json()
    assert h["ready"] is True and h["gpu"] == "Fake T4"
    assert set(h["versions"]) == {"voice_conds", "face", "idle", "filler_take", "filler_clip"}     # spec lab-call-phone-cache


# ---------------------------------------------------------------- setup

def test_setup_renders_every_timeline_and_reports_progress(lab):
    c, models, store = lab
    sid, status = ready(c)
    assert status["done"] and status["progress"] == 1.0 and status["error"] is None
    for tl in ("as_is", "fixed"):
        assert set(status["clips"][tl]) == {"idle"} | {n for n, _, _ in FILLERS}
        assert all(u.startswith(f"/clips/{sid}/") for u in status["clips"][tl].values())
    assert models.calls.count("voice") == 1
    s = store.get(sid)
    # Raw uploads are gone once rendered; the consent record stays with the session.
    assert not s.path("upload_photo.jpg").exists() and not s.path("upload_voice.wav").exists()
    assert s.path("consent.wav").exists()


def test_setup_rejects_silly_ages(lab):
    c, _, _ = lab
    files = {k: ("f", b"x") for k in ("photo", "script_video", "voice_sample", "consent_clip")}
    r = c.post("/setup", files=files, data={"chronological": "33", "as_is": "500", "fixed": "69"}, headers=AUTH)
    assert r.status_code == 400


# ---------------------------------------------------------------- speak

def speak(c, sid, sentences, timeline="as_is"):
    r = c.post("/speak", json={"session_id": sid, "timeline": timeline, "sentences": sentences}, headers=AUTH)
    assert r.status_code == 200
    return [json.loads(line) for line in r.text.splitlines() if line.strip()]


def test_speak_streams_one_clip_per_sentence_in_order(lab):
    c, _, _ = lab
    sid, _ = ready(c)
    lines = speak(c, sid, ["You slept too little.", "Start with thirty minutes."])
    assert [x.get("index") for x in lines[:-1]] == [0, 1]
    assert [x["text"] for x in lines[:-1]] == ["You slept too little.", "Start with thirty minutes."]
    assert all(x["lipsync"] and x["url"] for x in lines[:-1])
    assert lines[-1] == {"done": True}
    clip = c.get(lines[0]["url"], headers=AUTH)
    assert clip.status_code == 200 and clip.content.startswith(b"comp:")


def test_cached_sentence_is_not_rendered_again(lab):
    c, models, _ = lab
    sid, _ = ready(c)
    speak(c, sid, ["Same words."])
    n = len(models.calls)
    again = speak(c, sid, ["Same   words."])        # whitespace does not change the key
    assert len(models.calls) == n
    assert again[0]["lipsync"]


def test_slow_sentence_falls_back_to_voice_over_the_idle_loop(lab):
    c, models, _ = lab
    sid, _ = ready(c)
    models.slow.set()
    line = speak(c, sid, ["This one takes too long."])[0]
    assert line["lipsync"] is False and line["url"].endswith(".mp4")
    assert "voice_only" in models.calls


def test_failed_stage_is_reported_and_the_stream_goes_on(lab):
    # Spec lab-call-stuck-filler LS-3: an exception in a stage becomes {stage, error}; later sentences still render.
    c, models, _ = lab
    sid, _ = ready(c)
    real = models.lipsync
    calls = {"n": 0}

    def flaky(*a, **k):
        calls["n"] += 1
        if calls["n"] == 1:
            raise RuntimeError("CUDA out of memory")
        return real(*a, **k)

    models.lipsync = flaky
    lines = speak(c, sid, ["First one breaks.", "Second one works."])
    assert lines[0]["url"] is None and lines[0]["error"]["stage"] == "lipsync"
    assert "CUDA out of memory" in lines[0]["error"]["error"]
    assert lines[1]["url"] and "error" not in lines[1]
    assert lines[-1] == {"done": True}


def test_speak_checks_its_input(lab):
    c, _, _ = lab
    sid, _ = ready(c)
    assert c.post("/speak", json={"session_id": sid, "timeline": "sideways", "sentences": ["Hi."]}, headers=AUTH).status_code == 400
    assert c.post("/speak", json={"session_id": sid, "timeline": "as_is", "sentences": []}, headers=AUTH).status_code == 400
    assert c.post("/speak", json={"session_id": sid, "timeline": "as_is", "sentences": ["x" * 401]}, headers=AUTH).status_code == 400
    assert c.post("/speak", json={"session_id": "nope" * 6, "timeline": "as_is", "sentences": ["Hi."]}, headers=AUTH).status_code == 404


def test_prerender_caches_chip_answers(lab):
    c, _, _ = lab
    sid, _ = ready(c)
    body = {"session_id": sid, "timeline": "fixed", "items": [{"key": "chip_0", "sentences": ["It was worth it.", "Two years back."]}]}
    job = c.post("/prerender", json=body, headers=AUTH).json()
    j = {}
    for _ in range(300):
        j = c.get(job["status_url"], headers=AUTH).json()
        if j["done"]:
            break
        time.sleep(0.02)
    assert len(j["items"]["chip_0"]) == 2


# ---------------------------------------------------------------- delete and expiry

def test_delete_wipes_every_file(lab):
    c, _, store = lab
    sid, status = ready(c)
    url = status["clips"]["as_is"]["idle"]
    folder = store.root / sid
    assert any(folder.iterdir())
    assert c.delete(f"/session/{sid}", headers=AUTH).json() == {"deleted": True}
    assert not folder.exists()
    assert c.get(url, headers=AUTH).status_code == 404
    assert c.delete(f"/session/{sid}", headers=AUTH).status_code == 404


def test_old_sessions_are_wiped_after_two_hours(tmp_path):
    now = [1000.0]
    # Kept busy (a request every 10 min), a session still ends 2 h after it was made.
    store = SessionStore(tmp_path, clock=lambda: now[0])
    s = store.create()
    (s.root / "x.mp4").write_bytes(b"1")
    while now[0] + 600 < 1000.0 + 2 * 3600 - 1:
        now[0] += 600
        assert store.get(s.id) is not None
    now[0] = 1000.0 + 2 * 3600 + 1
    assert store.get(s.id) is None and not s.root.exists()


def test_clip_names_cannot_escape_the_session(lab):
    c, _, _ = lab
    sid, _ = ready(c)
    for bad in ("..%2Fx.mp4", "x.sh", "A.mp4"):
        assert c.get(f"/clips/{sid}/{bad}", headers=AUTH).status_code == 404


# ---------------------------------------------------------------- sentences and cache keys

def test_sentence_split_examples():
    assert split_sentences("You slept 6.2 hours. Start tonight! Was it worth it? Yes\u2026") == [
        "You slept 6.2 hours.", "Start tonight!", "Was it worth it?", "Yes\u2026"]
    assert split_sentences("Dr. Ghost says hi. Bye.") == ["Dr. Ghost says hi.", "Bye."]
    assert split_sentences('"Really?" she said. Fine.') == ['"Really?"', "she said.", "Fine."]
    assert split_sentences("   ") == []


@settings(max_examples=400, deadline=None)
@given(st.text(alphabet=st.characters(blacklist_categories=("Cs",)), max_size=300))
def test_splitter_never_loses_or_reorders_text(text):
    parts = split_sentences(text)
    assert " ".join(parts) == " ".join(text.split())
    assert all(p and p == p.strip() for p in parts)


@settings(max_examples=300, deadline=None)
@given(st.text(min_size=1, max_size=40), st.sampled_from(["as_is", "fixed"]), st.text(max_size=200))
def test_cache_key_is_stable(sid, timeline, text):
    k = clip_key(sid, timeline, text)
    assert k == clip_key(sid, timeline, text)
    assert k == clip_key(sid, timeline, "  " + "\n".join(text.split()) + " ")   # whitespace-insensitive
    assert len(k) == 32 and set(k) <= HEX


def test_cache_key_separates_sessions_timelines_and_words():
    assert clip_key("a", "as_is", "Hi.") != clip_key("b", "as_is", "Hi.")
    assert clip_key("a", "as_is", "Hi.") != clip_key("a", "fixed", "Hi.")
    assert clip_key("a", "as_is", "Hi.") != clip_key("a", "as_is", "Hi!")
    assert normalize_text(" a \n b ") == "a b"
