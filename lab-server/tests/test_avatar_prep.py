"""Spec lab-call-speed task 14: both futures' lip-sync avatars are made after setup, once, without holding up a call, and are dropped
with the session."""
import json
import threading
import time

from fastapi.testclient import TestClient

import flags
import server
from cache import SessionStore
from server import create_app
from test_server import AUTH, TOKEN, FakeModels, ready


class Avatars(FakeModels):
    def __init__(self, prep_s=0.0, fail_first=False):
        super().__init__()
        self.prepared, self.forgotten, self.prep_s, self.fail_first = [], [], prep_s, fail_first
        self.yielded = 0
        self._made = set()
        self.lock = threading.Lock()

    def animate_track(self, face, track, out):
        return self._w(out, "track")

    def prepare_avatar(self, base, should_yield=None):
        if self.fail_first and base.name.startswith('fixed'):
            self.fail_first = False
            raise RuntimeError("boom")
        if base.name in self._made:
            return "cached"
        for _ in range(5):                                  # five pieces
            if should_yield is not None and should_yield():
                self.yielded += 1
                return "yielded"
            time.sleep(self.prep_s)
        with self.lock:
            self._made.add(base.name)
            self.prepared.append(base.name)
        return "ready"

    def forget_avatars(self, root):
        self.forgotten.append(root)
        return 1


def make(tmp_path, models, on=True):
    flags.reset()
    flags.update({"idle_lipsync": True, "avatar_prep": on})
    store = SessionStore(tmp_path / "s")
    return TestClient(create_app(models, store, TOKEN, sentence_timeout=30.0)), store


def wait_for(cond, secs=10.0):
    t = time.time()
    while time.time() - t < secs:
        if cond():
            return True
        time.sleep(0.05)
    return False


def test_first_future_is_ready_at_setup_and_the_second_follows_in_the_background(tmp_path, monkeypatch):
    monkeypatch.setattr(server, "BG_QUIET_S", 0.0)
    m = Avatars()
    c, _ = make(tmp_path, m)
    sid, st = ready(c)
    assert st["done"] and m.prepared[:1] == ["as_is_lipbase.mp4"]       # before 'ready'
    assert wait_for(lambda: len(m.prepared) == 2)
    assert sorted(m.prepared) == ["as_is_lipbase.mp4", "fixed_lipbase.mp4"]       # each exactly once


def test_off_prepares_nothing_ahead(tmp_path):
    m = Avatars()
    c, _ = make(tmp_path, m, on=False)
    ready(c)
    time.sleep(0.5)
    assert m.prepared == []


def test_two_requests_never_do_the_same_work(tmp_path, monkeypatch):
    monkeypatch.setattr(server, "BG_QUIET_S", 0.0)
    m = Avatars(prep_s=0.1)
    c, _ = make(tmp_path, m)
    ready(c)
    assert wait_for(lambda: len(m.prepared) == 2, 15)
    assert len(set(m.prepared)) == len(m.prepared)


def test_a_call_line_makes_the_background_avatar_give_way(tmp_path, monkeypatch):
    monkeypatch.setattr(server, "BG_QUIET_S", 0.0)
    m = Avatars(prep_s=0.4)                                 # the background piece takes 2 s
    c, _ = make(tmp_path, m)
    sid, _ = ready(c)
    time.sleep(0.3)                                         # the second future is being prepared
    t0 = time.time()
    r = c.post("/speak", json={"session_id": sid, "timeline": "as_is", "sentences": ["Hello."], "request_id": "av-1"}, headers=AUTH)
    assert json.loads(r.text.splitlines()[0])["url"]
    assert time.time() - t0 < 3.0
    assert wait_for(lambda: len(m.prepared) == 2, 20)      # it still finishes, afterwards
    assert m.yielded >= 1


def test_one_background_failure_is_retried_once(tmp_path, monkeypatch):
    monkeypatch.setattr(server, "BG_QUIET_S", 0.0)
    m = Avatars(fail_first=True)
    c, _ = make(tmp_path, m)
    ready(c)
    assert wait_for(lambda: len(m.prepared) == 2)


def test_a_wiped_session_drops_its_avatars_from_memory(tmp_path, monkeypatch):
    monkeypatch.setattr(server, "BG_QUIET_S", 0.0)
    m = Avatars()
    c, store = make(tmp_path, m)
    sid, _ = ready(c)
    assert wait_for(lambda: len(m.prepared) == 2)
    store.wipe(sid)
    assert any(str(tmp_path / "s" / sid) in f for f in m.forgotten)
