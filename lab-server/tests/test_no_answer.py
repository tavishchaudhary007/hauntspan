"""Spec lab-call-no-answer NA-1, NA-2, NA-5 (lab side): one /speak at a time per session, cancel, request ids, logs."""
import json
import threading
import time

import pytest
from fastapi.testclient import TestClient

from cache import SessionStore
from server import SpeakJob, create_app
from test_server import AUTH, TOKEN, FakeModels, ready


class GatedModels(FakeModels):
    """tts waits on [gate] once [gated] is on, so a test can hold a request inside a stage."""

    def __init__(self):
        super().__init__()
        self.gate, self.entered, self.gated = threading.Event(), threading.Event(), False
        self.tts_calls = 0

    def tts(self, text, voice, timeline, out):
        if self.gated:
            self.tts_calls += 1
            self.entered.set()
            self.gate.wait(10)
        return super().tts(text, voice, timeline, out)


@pytest.fixture()
def lab(tmp_path):
    models = GatedModels()
    app = create_app(models, SessionStore(tmp_path / "sessions"), TOKEN, sentence_timeout=30.0)
    with TestClient(app) as c:
        yield c, models


def body(sid, rid, text="You slept too little."):
    return {"session_id": sid, "timeline": "as_is", "sentences": [text], "request_id": rid}


def post_async(c, payload):
    box = {}

    def run():
        r = c.post("/speak", json=payload, headers=AUTH)
        box["status"] = r.status_code
        box["lines"] = [json.loads(x) for x in r.text.splitlines() if x.strip()]

    t = threading.Thread(target=run, daemon=True)
    t.start()
    return t, box


def lip_calls(models):
    return [x for x in models.calls if x.startswith("lip:")]


def test_health_reports_the_shared_fallback_time(lab):
    c, _ = lab
    assert c.get("/health", headers=AUTH).json()["speak_fallback_s"] == 30.0


def test_a_repeated_request_id_returns_the_same_job_not_a_new_render(lab):
    c, models = lab
    sid, _ = ready(c)
    models.gated, models.gate = True, threading.Event()
    models.gate.set()
    first = c.post("/speak", json=body(sid, "turn-1"), headers=AUTH).text
    n = models.tts_calls
    again = c.post("/speak", json=body(sid, "turn-1"), headers=AUTH).text
    assert again == first and '"done": true' in again
    assert models.tts_calls == n == 1                 # rendered once


def test_a_new_request_cancels_the_older_one_and_only_the_newest_is_spoken(lab):
    c, models = lab
    sid, _ = ready(c)
    base = len(lip_calls(models))
    models.gated = True
    a, box_a = post_async(c, body(sid, "turn-1"))
    assert models.entered.wait(5)                     # A is inside its TTS stage
    b, box_b = post_async(c, body(sid, "turn-2", "Start with thirty minutes."))
    time.sleep(0.4)
    models.gate.set()                                 # the TTS of A finishes; its next stage must not start
    a.join(10); b.join(10)
    assert box_a["status"] == 200 and not any(x.get("url") for x in box_a["lines"])
    assert not any(x.get("done") for x in box_a["lines"])          # cancelled: no clip, no done line
    assert box_b["lines"][-1] == {"done": True} and box_b["lines"][0]["url"]
    assert len(lip_calls(models)) - base == 1         # only B reached lip sync
    assert models.tts_calls == 2


def test_cancel_route_stops_the_render_between_stages(lab):
    c, models = lab
    sid, _ = ready(c)
    base = len(lip_calls(models))
    models.gated = True
    a, box = post_async(c, body(sid, "turn-9"))
    assert models.entered.wait(5)
    r = c.post("/speak/cancel", json={"session_id": sid, "request_id": "turn-9"}, headers=AUTH)
    assert r.status_code == 200 and r.json() == {"cancelled": 1}
    models.gate.set()
    a.join(10)
    assert box["lines"] == []                         # nothing was produced for a cancelled request
    assert len(lip_calls(models)) == base            # the stage after TTS never started
    # Nothing running: still 200, nothing stopped. An unknown session is a 404.
    assert c.post("/speak/cancel", json={"session_id": sid}, headers=AUTH).json() == {"cancelled": 0}
    assert c.post("/speak/cancel", json={"session_id": "nope" * 6}, headers=AUTH).status_code == 404


def test_a_cancelled_request_id_can_be_rendered_again_for_the_retry(lab):
    c, models = lab
    sid, _ = ready(c)
    models.gated = True
    a, _ = post_async(c, body(sid, "turn-5"))
    assert models.entered.wait(5)
    c.post("/speak/cancel", json={"session_id": sid, "request_id": "turn-5"}, headers=AUTH)
    models.gate.set()
    a.join(10)
    lines = [json.loads(x) for x in c.post("/speak", json=body(sid, "turn-5"), headers=AUTH).text.splitlines() if x.strip()]
    assert lines[0]["url"] and lines[-1] == {"done": True}       # the retry under the same id renders for real


def test_the_last_reader_leaving_before_the_job_is_done_cancels_it():
    j = SpeakJob("x")
    j.readers = 2
    j.leave()
    assert not j.cancel.is_set()                      # another reader is still there
    j.leave()
    assert j.cancel.is_set()
    done = SpeakJob("y")
    done.readers, done.done = 1, True
    done.leave()
    assert not done.cancel.is_set()                   # a finished job is left alone


def test_a_bad_request_id_is_refused(lab):
    c, _ = lab
    sid, _ = ready(c)
    for bad in ("../x", "a b", "x" * 41, ""):
        assert c.post("/speak", json=body(sid, bad), headers=AUTH).status_code == 400


def test_speak_lines_carry_the_request_id_and_one_summary_line(lab, capsys):
    c, _ = lab
    sid, _ = ready(c)
    c.post("/speak", json=body(sid, "turn-7"), headers=AUTH)
    time.sleep(0.3)
    out = capsys.readouterr().out
    speak_lines = [x for x in out.splitlines() if x.startswith("[speak]") and "turn-7" in x]
    assert speak_lines and all(f"{sid[:6]} turn-7 as_is" in x for x in speak_lines)
    summary = [x for x in speak_lines if " summary: " in x]
    assert len(summary) == 1 and "first clip" in summary[0] and "first lip-synced" in summary[0] and "done" in summary[0]
    assert "You slept too little" not in out                         # never the sentence text
