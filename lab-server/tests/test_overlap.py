"""Spec lab-call-speed SP-6 (task 10): the next sentence's voice is made while this one is in lip sync (flag `overlap`, off by default)."""
import json
import threading
import time

import pytest
from fastapi.testclient import TestClient

import flags
from cache import SessionStore
from server import create_app
from test_server import AUTH, TOKEN, FakeModels, ready


class Ordered(FakeModels):
    """Logs when each voice starts and when each lip sync starts and ends; the first lip sync is slow, so a voice made ahead shows."""

    def __init__(self, free_vram=None, tts_fails_once_for=None):
        super().__init__()
        self.events, self.lip_running, self.max_lip = [], 0, 0
        self.lock = threading.Lock()
        self.free = free_vram
        self.fail_once = tts_fails_once_for
        self.lips = 0
        if free_vram is None:
            self.free_vram_bytes = None
        else:
            self.free_vram_bytes = lambda: free_vram

    def tts(self, text, voice, timeline, out):
        with self.lock:
            self.events.append(f"tts:{text}")
        if self.fail_once and text == self.fail_once:
            self.fail_once = None
            raise RuntimeError("voice failed once")
        return super().tts(text, voice, timeline, out)

    def lipsync(self, base, start_s, audio, out):
        with self.lock:
            self.lips += 1
            n = self.lips
            self.lip_running += 1
            self.max_lip = max(self.max_lip, self.lip_running)
            self.events.append(f"lip_start:{n}")
        time.sleep(0.4 if n == 1 else 0.05)             # the first sentence's lip sync is the long one
        out_path = super().lipsync(base, start_s, audio, out)
        with self.lock:
            self.lip_running -= 1
            self.events.append(f"lip_end:{n}")
        return out_path


def make(tmp_path, models):
    flags.reset()
    return create_app(models, SessionStore(tmp_path / "sessions"), TOKEN, sentence_timeout=30.0)


def speak_two(c, sid, rid="o-1"):
    r = c.post("/speak", json={"session_id": sid, "timeline": "as_is", "sentences": ["First one.", "Second one."], "request_id": rid}, headers=AUTH)
    return [json.loads(x) for x in r.text.splitlines() if x.strip()]


def setup_and_reset(c, models):
    sid, _ = ready(c)
    time.sleep(0.3)                                    # the warm-up line
    models.events.clear(); models.lips = 0; models.max_lip = 0
    return sid


def test_it_is_off_by_default_so_the_second_voice_waits_for_the_first_sentence_to_finish(tmp_path):
    """Since 3 Dec the default is on (user decision); off still gives the old order."""
    models = Ordered()
    with TestClient(make(tmp_path, models)) as c:
        sid = setup_and_reset(c, models)
        assert flags.get("overlap") is True
        flags.update({"overlap": False})
        lines = speak_two(c, sid)
        assert [x["lipsync"] for x in lines if "index" in x] == [True, True]
        ev = models.events
        assert ev.index("tts:Second one.") > ev.index("lip_end:1")             # as today: after the first clip is done


def test_with_the_flag_on_the_second_voice_is_made_while_the_first_sentence_is_in_lip_sync(tmp_path):
    models = Ordered()
    with TestClient(make(tmp_path, models)) as c:
        sid = setup_and_reset(c, models)
        flags.update({"overlap": True})
        lines = speak_two(c, sid)
        assert [x["index"] for x in lines if "index" in x] == [0, 1] and lines[-1] == {"done": True}
        ev = models.events
        assert ev.index("tts:Second one.") < ev.index("lip_end:1")             # the voice ran inside the first lip sync
        assert models.max_lip == 1                                             # never two lip syncs at once
        flags.reset()


def test_the_overlap_gives_the_same_clips_in_the_same_order(tmp_path):
    models = Ordered()
    with TestClient(make(tmp_path, models)) as c:
        sid = setup_and_reset(c, models)
        off = speak_two(c, sid, "o-off")
        flags.update({"overlap": True})
        # a fresh session, so nothing is cached from the first request
        sid2 = setup_and_reset(c, models)
        on = speak_two(c, sid2, "o-on")
        strip = lambda ls: [(x["index"], x["text"], x["lipsync"]) for x in ls if "index" in x]      # noqa: E731
        assert strip(on) == strip(off)
        flags.reset()


def test_it_does_not_overlap_when_there_is_too_little_free_vram(tmp_path):
    models = Ordered(free_vram=1_000_000_000)           # 1 GB free: under the 2.5 GB floor
    with TestClient(make(tmp_path, models)) as c:
        sid = setup_and_reset(c, models)
        flags.update({"overlap": True})
        speak_two(c, sid)
        ev = models.events
        assert ev.index("tts:Second one.") > ev.index("lip_end:1")
        flags.reset()
    big = Ordered(free_vram=8_000_000_000)
    with TestClient(make(tmp_path / "big", big)) as c:
        sid = setup_and_reset(c, big)
        flags.update({"overlap": True})
        speak_two(c, sid)
        assert big.events.index("tts:Second one.") < big.events.index("lip_end:1")
        flags.reset()


def test_a_voice_that_fails_ahead_is_made_again_the_normal_way(tmp_path):
    models = Ordered(tts_fails_once_for="Second one.")
    with TestClient(make(tmp_path, models)) as c:
        sid = setup_and_reset(c, models)
        flags.update({"overlap": True})
        lines = speak_two(c, sid)
        assert [x["lipsync"] for x in lines if "index" in x] == [True, True] and lines[-1] == {"done": True}
        assert models.events.count("tts:Second one.") == 2           # once ahead (failed), once the normal way
        flags.reset()
