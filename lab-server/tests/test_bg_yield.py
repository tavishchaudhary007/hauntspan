"""Fix 3 Dec: a /prerender (chip answers, greetings) never holds up a call line. Seen on Colab: a call line waited 90 s with no
stage run while the chip prerender started at setup kept the single GPU lane busy."""
import json
import threading
import time

from fastapi.testclient import TestClient

import flags
import server
from cache import SessionStore
from server import create_app
from test_server import AUTH, TOKEN, FakeModels, ready


class Slow(FakeModels):
    """Each lip sync takes 0.3 s and is logged with the text's audio file, so the order of work shows."""

    def __init__(self):
        super().__init__()
        self.order, self.lock = [], threading.Lock()

    def tts(self, text, voice, timeline, out):
        with self.lock:
            self.order.append(text)
        return super().tts(text, voice, timeline, out)

    def lipsync(self, base, start_s, audio, out):
        time.sleep(0.3)
        return super().lipsync(base, start_s, audio, out)


def test_a_call_line_goes_before_the_waiting_prerender_sentences(tmp_path, monkeypatch):
    monkeypatch.setattr(server, "BG_QUIET_S", 0.5)
    flags.reset()
    models = Slow()
    c = TestClient(create_app(models, SessionStore(tmp_path / "s"), TOKEN, sentence_timeout=30.0))
    sid, _ = ready(c)
    time.sleep(0.5)                                     # the warm-up line
    models.order.clear()
    chips = [f"Chip line number {i}." for i in range(6)]
    job = c.post("/prerender", json={"session_id": sid, "timeline": "as_is", "items": [{"key": "chip_0", "sentences": chips}]}, headers=AUTH).json()["job"]
    time.sleep(0.4)                                     # the prerender has started its first sentence
    t0 = time.time()
    r = c.post("/speak", json={"session_id": sid, "timeline": "as_is", "sentences": ["Answer now."], "request_id": "a-1"}, headers=AUTH)
    took = time.time() - t0
    lines = [json.loads(x) for x in r.text.splitlines() if x.strip()]
    assert lines[0]["url"] and lines[0]["lipsync"] is True
    assert took < 3.0, f"the call line waited {took:.1f} s behind the prerender"
    done_before = models.order.index("Answer now.")
    assert done_before <= 2, models.order          # at most the sentence that was already running went first
    for _ in range(200):
        st = c.get(f"/prerender/{job}", headers=AUTH).json()
        if st["done"]:
            break
        time.sleep(0.1)
    assert st["done"] and len(st["items"]["chip_0"]) == 6 and all(st["synced"]["chip_0"])   # the prerender still finishes, whole


def test_a_prerender_in_another_session_gives_way_too(tmp_path, monkeypatch):
    """The phone's background build opens its own session next to the call's; its prerender must not slow the call."""
    monkeypatch.setattr(server, "BG_QUIET_S", 0.5)
    flags.reset()
    models = Slow()
    c = TestClient(create_app(models, SessionStore(tmp_path / "s"), TOKEN, sentence_timeout=30.0))
    bg, _ = ready(c)
    call, _ = ready(c)
    time.sleep(0.6)
    chips = [f"Background line {i}." for i in range(6)]
    c.post("/prerender", json={"session_id": bg, "timeline": "as_is", "items": [{"key": "chip_0", "sentences": chips}]}, headers=AUTH)
    time.sleep(0.4)
    t0 = time.time()
    r = c.post("/speak", json={"session_id": call, "timeline": "as_is", "sentences": ["Call line."], "request_id": "c-1"}, headers=AUTH)
    took = time.time() - t0
    lines = [json.loads(x) for x in r.text.splitlines() if x.strip()]
    assert lines[0]["url"] and took < 3.0, f"the call line waited {took:.1f} s behind another session's prerender"


class SlowLip(FakeModels):
    def lipsync(self, base, start_s, audio, out):
        time.sleep(1.0)
        return super().lipsync(base, start_s, audio, out)

    def probe_batches(self):
        time.sleep(5.0)                                 # a slow probe must not hold up a call either
        return {"unet_and_decode": {"batch": 8}}


def test_a_call_line_does_not_wait_for_the_warm_up_line(tmp_path, monkeypatch):
    """Seen on Colab 3 Dec: the warm-up line (and its batch probe) held the render lock and a call line waited 105 s."""
    monkeypatch.setattr(server, "BG_QUIET_S", 0.5)
    monkeypatch.setenv("LAB_WARMUP", "1")
    flags.reset()
    import server as srv
    c = TestClient(create_app(SlowLip(), SessionStore(tmp_path / "s"), TOKEN, sentence_timeout=30.0))
    sid, _ = ready(c)                                    # the warm-up starts now
    time.sleep(0.2)
    t0 = time.time()
    r = c.post("/speak", json={"session_id": sid, "timeline": "as_is", "sentences": ["Hello there."], "request_id": "w-1"}, headers=AUTH)
    took = time.time() - t0
    lines = [json.loads(x) for x in r.text.splitlines() if x.strip()]
    assert lines[0]["url"] and lines[0]["lipsync"] is True
    assert took < 4.0, f"the call line waited {took:.1f} s for the warm-up"
    h = c.get("/health", headers=AUTH).json()
    assert h["warmup"]["state"] in ("pending", "done")   # it gave way (or had finished); it never failed the call


def test_by_default_there_is_no_warm_up_so_the_first_call_line_starts_at_once(tmp_path, monkeypatch):
    """Colab log oZvcIw 3 Dec: a runaway warm-up voice (527 frames) made a 79 s motion stage and the first call line waited 140 s."""
    monkeypatch.delenv("LAB_WARMUP", raising=False)
    flags.reset()
    models = SlowLip()
    c = TestClient(create_app(models, SessionStore(tmp_path / "s"), TOKEN, sentence_timeout=30.0))
    sid, _ = ready(c)
    assert c.get("/health", headers=AUTH).json()["warmup"]["state"] == "pending"
    t0 = time.time()
    r = c.post("/speak", json={"session_id": sid, "timeline": "as_is", "sentences": ["Straight away."], "request_id": "d-1"}, headers=AUTH)
    assert [json.loads(x) for x in r.text.splitlines() if x.strip()][0]["url"]
    assert time.time() - t0 < 3.0
