"""Spec future-self-background-preparation BP-14 to BP-17: a cancelled build stops its GPU work, an abandoned one is cancelled after
the grace period, none runs past the deadline, and a finished session keeps its 15 min idle rule."""
import threading
import time

from fastapi.testclient import TestClient

import flags
from cache import SessionStore
from server import Cancelled, GuardedPool, create_app
from test_server import AUTH, TOKEN, FakeModels, upload


class SlowAging(FakeModels):
    """Aging blocks until [go] is set, so a test can cancel while a stage is running."""

    def __init__(self):
        super().__init__()
        self.go = threading.Event()
        self.started = threading.Event()

    def age(self, photo, chronological, target, out):
        self.started.set()
        self.go.wait(10)
        return super().age(photo, chronological, target, out)


def _lab(tmp_path, models, **store_kw):
    flags.reset()
    store = SessionStore(tmp_path / "s", **store_kw)
    return TestClient(create_app(models, store, TOKEN, sentence_timeout=30.0)), store


def _wait(pred, s=10.0):
    end = time.time() + s
    while time.time() < end:
        if pred():
            return True
        time.sleep(0.02)
    return False


def test_delete_stops_the_build_after_the_stage_in_progress(tmp_path, capfd):
    m = SlowAging()
    c, store = _lab(tmp_path, m)
    sid = upload(c).json()["session_id"]
    assert m.started.wait(5)                       # the first aging stage is running
    before = list(m.calls)
    assert c.delete(f"/session/{sid}", headers=AUTH).status_code == 200
    m.go.set()                                     # the running stage finishes...
    time.sleep(0.8)
    out = capfd.readouterr().out
    assert "cancelled (deleted)" in out and "after the cancel" in out, out
    after = m.calls[len(before):]
    # ...and nothing after it runs: no motion, no idle loop, no filler voice, no think clip.
    assert all(not x.startswith(("animate", "tts", "lipsync", "composite", "silent")) for x in after), after


def test_queued_gpu_work_of_a_cancelled_session_never_runs(tmp_path):
    pool = GuardedPool(max_workers=1)
    root = tmp_path / "abcdefghijklmnopqrstuv"
    root.mkdir()
    ran = []
    pool.cancel_root(root)
    f = pool.submit(lambda p: ran.append(p), root / "x.mp4")
    try:
        f.result(5)
        raise AssertionError("ran")
    except Cancelled:
        pass
    other = tmp_path / "abcdefghijklmnopqrstuvX"             # a different session whose name starts the same still runs
    other.mkdir()
    pool.submit(lambda p: ran.append(p), other / "x.mp4").result(5)
    assert ran == [other / "x.mp4"]
    pool.shutdown()


def test_a_build_with_no_poll_for_the_grace_period_is_cancelled(tmp_path, capfd):
    m = SlowAging()
    c, store = _lab(tmp_path, m, grace=0.3, deadline=60.0)
    sid = upload(c).json()["session_id"]
    assert m.started.wait(5)
    time.sleep(0.5)                                # no poll for longer than the grace period
    assert store.sweep() == 1
    m.go.set()
    assert _wait(lambda: "cancelled (grace)" in capfd.readouterr().out)
    assert c.get(f"/build/{sid}", headers=AUTH).status_code == 404


def test_polling_keeps_a_build_alive_and_the_gap_is_logged(tmp_path, capfd):
    m = SlowAging()
    c, store = _lab(tmp_path, m, grace=0.6, deadline=60.0)
    sid = upload(c).json()["session_id"]
    assert m.started.wait(5)
    for _ in range(4):                             # 1.2 s in all, but never 0.6 s without a poll
        time.sleep(0.3)
        assert c.get(f"/setup/{sid}", headers=AUTH).status_code == 200
        assert store.sweep() == 0
    m.go.set()
    assert _wait(lambda: c.get(f"/setup/{sid}", headers=AUTH).json()["done"])
    out = capfd.readouterr().out
    assert "ready in" in out and "longest poll gap" in out


def test_no_build_runs_past_the_deadline(tmp_path, capfd):
    m = SlowAging()
    c, store = _lab(tmp_path, m, grace=60.0, deadline=0.3)
    sid = upload(c).json()["session_id"]
    assert m.started.wait(5)
    time.sleep(0.5)
    c.get(f"/setup/{sid}", headers=AUTH)          # polled, still past the deadline
    store.sweep()
    m.go.set()
    assert _wait(lambda: "cancelled (deadline)" in capfd.readouterr().out)


def test_a_finished_session_keeps_the_idle_rule_not_the_grace(tmp_path):
    c, store = _lab(tmp_path, FakeModels(), grace=0.1, deadline=0.1)
    sid = upload(c).json()["session_id"]
    assert _wait(lambda: c.get(f"/setup/{sid}", headers=AUTH).json()["done"])
    time.sleep(0.3)                                # past grace and deadline, but the build is over
    assert store.sweep() == 0
    assert c.get(f"/setup/{sid}", headers=AUTH).status_code == 200
