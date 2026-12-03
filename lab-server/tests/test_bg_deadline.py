"""Spec lab-call-speed task 13: a background render waits against one deadline, and waiting never uses up a try.
Seen 3 Dec: 'prerender gave up after 30 tries' came after only 15 s, because every 0.5 s wait for a busy render lock used a try."""
import time

from fastapi.testclient import TestClient

import flags
import server
from cache import SessionStore
from server import create_app
from test_server import AUTH, TOKEN, FakeModels, ready


def _start(tmp_path, monkeypatch, **patch):
    monkeypatch.setattr(server, "BG_QUIET_S", 0.0)
    for k, v in patch.items():
        monkeypatch.setattr(server, k, v)
    flags.reset()
    store = SessionStore(tmp_path / "s")
    c = TestClient(create_app(FakeModels(), store, TOKEN, sentence_timeout=30.0))
    sid, _ = ready(c)
    return c, store, sid


def _prerender(c, sid):
    job = c.post("/prerender", json={"session_id": sid, "timeline": "as_is",
                                     "items": [{"key": "chip_0", "sentences": ["One chip line."]}]}, headers=AUTH).json()["job"]
    for _ in range(300):
        st = c.get(f"/prerender/{job}", headers=AUTH).json()
        if st["done"]:
            return st
        time.sleep(0.1)
    raise AssertionError("prerender never finished")


def test_waiting_for_the_render_lock_does_not_use_up_tries(tmp_path, monkeypatch, capfd):
    c, store, sid = _start(tmp_path, monkeypatch, BG_TRIES=2)       # 2 tries, but the lock stays busy for about 6 waits
    s = store.get(sid)
    s.render_lock.acquire()
    import threading
    threading.Timer(3.0, s.render_lock.release).start()
    st = _prerender(c, sid)
    assert st["items"]["chip_0"] and st["synced"]["chip_0"] == [True]       # it rendered once the lock was free
    assert "gave up" not in capfd.readouterr().out


def test_the_deadline_bounds_the_wait_and_the_log_says_why(tmp_path, monkeypatch, capfd):
    c, store, sid = _start(tmp_path, monkeypatch, BG_DEADLINE_S=1.5)
    s = store.get(sid)
    s.render_lock.acquire()                                          # never released during the run
    try:
        t0 = time.time()
        st = _prerender(c, sid)
        took = time.time() - t0
    finally:
        s.render_lock.release()
    out = capfd.readouterr().out
    assert took < 6.0, took
    assert "gave up after 2 s of waiting" in out or "gave up after 1 s of waiting" in out, out
    assert st["done"] and st["synced"]["chip_0"] != [True]


def test_a_wiped_session_stops_the_background_render(tmp_path, monkeypatch, capfd):
    c, store, sid = _start(tmp_path, monkeypatch, BG_DEADLINE_S=60.0)
    s = store.get(sid)
    s.render_lock.acquire()
    import threading
    threading.Timer(1.0, lambda: store.wipe(sid)).start()
    t0 = time.time()
    st = _prerender(c, sid)
    s.render_lock.release()
    assert time.time() - t0 < 8.0
    assert st["done"]
    assert "session was closed or expired" in capfd.readouterr().out
