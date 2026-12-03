"""Spec lab-call-speed SP-3 (task 2): one dummy line per server process, after the first session is ready."""
import threading
import time

import pytest
from fastapi.testclient import TestClient

from cache import SessionStore
from server import create_app
from test_server import AUTH, TOKEN, FakeModels, ready


@pytest.fixture(autouse=True)
def _warmup_on(monkeypatch):
    """The warm-up is off by default since 3 Dec (LAB_WARMUP=1 turns it on); these tests are about it, so it is on."""
    monkeypatch.setenv("LAB_WARMUP", "1")


class Spy(FakeModels):
    def __init__(self, fail=False):
        super().__init__()
        self.texts, self.fail = [], fail

    def tts(self, text, voice, timeline, out):
        self.texts.append(text)
        if self.fail and text == "Hm.":
            raise RuntimeError("cuda setup failed")
        return super().tts(text, voice, timeline, out)


def make(tmp_path, models):
    return create_app(models, SessionStore(tmp_path / "sessions"), TOKEN, sentence_timeout=30.0)


def wait_state(c, want, secs=5.0):
    end = time.time() + secs
    while time.time() < end:
        w = c.get("/health", headers=AUTH).json()["warmup"]
        if w["state"] in want:
            return w
        time.sleep(0.02)
    raise AssertionError(f"warm-up never reached {want}: {w}")


def test_one_dummy_line_runs_once_per_process_and_leaves_nothing_behind(tmp_path):
    models = Spy()
    with TestClient(make(tmp_path, models)) as c:
        assert c.get("/health", headers=AUTH).json()["warmup"]["state"] == "pending"
        sid, _ = ready(c)
        w = wait_state(c, {"done"})
        assert w["seconds"] is not None and w["error"] is None
        assert models.texts.count("Hm.") == 1
        sid2, _ = ready(c)                                      # a second session: no second warm-up
        time.sleep(0.3)
        assert models.texts.count("Hm.") == 1
        root = tmp_path / "sessions" / sid
        assert not [p for p in root.glob("*") if p.name.startswith("warmup")]
        # the line is not a clip of the session: the setup status lists only its own clips
        st = c.get(f"/setup/{sid}", headers=AUTH).json()
        assert all("warmup" not in u for tl in st["clips"].values() for u in tl.values())


def test_a_failing_warm_up_never_breaks_the_setup_and_is_not_retried(tmp_path):
    models = Spy(fail=True)
    with TestClient(make(tmp_path, models)) as c:
        sid, status = ready(c)
        assert status["done"] and status["error"] is None
        w = wait_state(c, {"failed"})
        assert w["error"] == "RuntimeError"
        ready(c)
        time.sleep(0.3)
        assert models.texts.count("Hm.") == 1                    # tried once, not again
        # and a real line still renders
        r = c.post("/speak", json={"session_id": sid, "timeline": "as_is", "sentences": ["You slept too little."]}, headers=AUTH)
        assert r.status_code == 200 and '"url"' in r.text


class FirstLockedStore(SessionStore):
    """The first session is created with its render lock held, like a real /speak rendering at that moment."""

    def __init__(self, *a, **k):
        super().__init__(*a, **k)
        self.n = 0

    def create(self):
        s = super().create()
        self.n += 1
        if self.n == 1:
            s.render_lock.acquire()
        return s


def test_it_gives_way_to_a_real_request_and_warms_up_after_the_next_session(tmp_path):
    models = Spy()
    app = create_app(models, FirstLockedStore(tmp_path / "sessions"), TOKEN, sentence_timeout=30.0)
    with TestClient(app) as c:
        ready(c)
        time.sleep(0.4)
        assert c.get("/health", headers=AUTH).json()["warmup"]["state"] == "pending"      # it did not wait for, or take, the lock
        assert "Hm." not in models.texts
        ready(c)                                                  # the next session is free
        wait_state(c, {"done"})
        assert models.texts.count("Hm.") == 1


class Probing(Spy):
    def __init__(self, fail=False):
        super().__init__()
        self.probes, self.probe_fails = 0, fail

    def probe_batches(self):
        self.probes += 1
        if self.probe_fails:
            raise RuntimeError("no gpu")
        return {"gpu": "Fake T4", "unet_and_decode": {"batch": 32}}


def test_the_warm_up_probes_the_batch_sizes_once_and_reports_them(tmp_path, monkeypatch):
    monkeypatch.setenv("LAB_BATCH_PROBE", "1")
    models = Probing()
    with TestClient(make(tmp_path, models)) as c:
        sid, _ = ready(c)
        w = wait_state(c, {"done"})
        assert w["batches"] == {"gpu": "Fake T4", "unet_and_decode": {"batch": 32}} and models.probes == 1
        ready(c)
        time.sleep(0.3)
        assert models.probes == 1                                      # once per process


def test_a_failing_probe_leaves_the_starting_sizes_and_never_breaks_the_warm_up(tmp_path, monkeypatch):
    monkeypatch.setenv("LAB_BATCH_PROBE", "1")
    models = Probing(fail=True)
    with TestClient(make(tmp_path, models)) as c:
        ready(c)
        w = wait_state(c, {"done"})
        assert w["batches"] == {"error": "RuntimeError"}


def test_the_probe_can_be_switched_off(tmp_path, monkeypatch):
    monkeypatch.setenv("LAB_BATCH_PROBE", "0")
    models = Probing()
    with TestClient(make(tmp_path, models)) as c:
        ready(c)
        w = wait_state(c, {"done"})
        assert models.probes == 0 and w["batches"] is None



class Sized(Spy):
    def __init__(self):
        super().__init__()
        self.sizes = {"unet_and_decode": 16, "vae_encode": 16, "face_parse": 16}

    def get_batches(self):
        return dict(self.sizes)

    def set_batches(self, sizes):
        for k, v in sizes.items():
            if k not in self.sizes or v < 1:
                raise ValueError(k)
        self.sizes.update(sizes)
        return dict(self.sizes)


def test_batches_route_reads_and_sets_the_sizes_and_refuses_bad_ones(tmp_path):
    with TestClient(make(tmp_path, Sized())) as c:
        assert c.get("/batches", headers=AUTH).json()["unet_and_decode"] == 16
        assert c.post("/batches", json={"unet_and_decode": 32}, headers=AUTH).json()["unet_and_decode"] == 32
        assert c.post("/batches", json={"nope": 8}, headers=AUTH).status_code == 400
        assert c.post("/batches", json={"vae_encode": 0}, headers=AUTH).status_code == 400
        assert c.get("/batches").status_code == 401
    with TestClient(make(tmp_path / "other", Spy())) as c:
        assert c.get("/batches", headers=AUTH).status_code == 501                   # a lab without batch sizes
