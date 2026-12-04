"""Spec lab-call-startup-latency task 12: GPU queue wait apart from run time, the /timings list, memory in /health."""
import json
import time

import pytest
from fastapi.testclient import TestClient

from cache import SessionStore
from server import GuardedPool, create_app
from test_server import AUTH, TOKEN, FakeModels, ready


@pytest.fixture()
def lab(tmp_path):
    app = create_app(FakeModels(), SessionStore(tmp_path / "sessions"), TOKEN, sentence_timeout=30.0)
    with TestClient(app) as c:
        yield c


def test_a_speak_report_has_the_gpu_wait_and_is_listed_in_timings(lab):
    sid, _ = ready(lab)
    lab.post("/speak", json={"session_id": sid, "timeline": "as_is", "sentences": ["You slept too little."], "request_id": "r1"},
             headers=AUTH)
    rows = lab.get("/timings", headers=AUTH).json()
    assert rows, "no report listed"
    last = rows[-1]
    assert set(last["gpu_wait"]) == {"jobs", "wait_total", "wait_max", "run_total"}
    assert last["gpu_wait"]["jobs"] >= 1
    assert "stages" in last and "state" in last
    text = json.dumps(rows)
    assert "You slept" not in text                      # no sentence text in the list


def test_the_pool_measures_how_long_a_job_waited_behind_a_running_one():
    pool = GuardedPool(max_workers=1)
    GuardedPool.waits.clear()
    pool.submit(time.sleep, 0.3)
    f = pool.submit(lambda: None)
    f.result()
    waits = [w for w in GuardedPool.waits if w[3] == "<lambda>"]
    assert waits and waits[-1][1] >= 0.2                # waited for the 0.3 s job
    pool.shutdown()


def test_health_reports_memory_and_the_gpu_queue(lab):
    h = lab.get("/health", headers=AUTH).json()
    assert isinstance(h["memory"], dict)
    assert h["gpu_queue"] >= 0
