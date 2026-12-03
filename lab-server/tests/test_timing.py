"""Spec lab-call-speed SP-1: stage timing, flags, the lab's timing line and the benchmark cell's parser (all on fakes)."""
import json
import time

import pytest
from fastapi.testclient import TestClient

import benchmark
import flags
import timing
from cache import SessionStore
from server import create_app
from test_server import AUTH, TOKEN, FakeModels, ready


class Clock:
    def __init__(self):
        self.t = 0.0

    def __call__(self):
        return self.t


def test_stage_timer_adds_up_nested_names_and_marks_the_first_time_only():
    clk = Clock()
    t = timing.StageTimer(clock=clk)
    with t.stage("lp.execute"):
        clk.t += 2.0
        with t.stage("lp.warp_decode"):
            clk.t += 0.5
    with t.stage("lp.warp_decode"):
        clk.t += 0.25
    t.mark("first_audio")
    clk.t += 9
    t.mark("first_audio")
    snap = t.snapshot()
    assert snap["sub"] == {"lp.execute": 2.5, "lp.warp_decode": 0.75}      # a parent includes the steps under it
    assert snap["calls"] == {"lp.execute": 1, "lp.warp_decode": 2}
    assert snap["marks"] == {"first_audio": 2.75}


def test_without_an_active_timer_everything_is_a_no_op():
    with timing.stage("mt.unet"):
        pass
    timing.mark("first_frame")
    assert timing.current() is None


def test_the_active_timer_follows_the_work_into_pool_threads():
    t = timing.StageTimer()
    pool = timing.CtxPool(max_workers=1)

    def work():
        with timing.stage("mt.unet"):
            time.sleep(0.01)
        timing.mark("first_frame")

    with timing.active(t):
        pool.submit(work).result()
    assert "mt.unet" in t.totals and "first_frame" in t.marks
    assert timing.current() is None                      # and the context is clean again


def test_stages_wait_for_the_gpu_at_both_ends_when_a_sync_is_set():
    calls = []
    timing.set_sync(lambda: calls.append(1))
    try:
        t = timing.StageTimer()
        with t.stage("mt.unet"):
            pass
        assert len(calls) == 2
        timing.set_sync(lambda: 1 / 0)                   # a failing sync never breaks a render
        with t.stage("mt.vae_decode"):
            pass
    finally:
        timing.set_sync(None)
    assert set(t.totals) == {"mt.unet", "mt.vae_decode"}


def test_wrap_timed_wraps_what_exists_skips_the_rest_and_never_wraps_twice():
    class Wrapper:
        def warp_decode(self, x):
            return x * 2

    w = Wrapper()
    assert timing.wrap_timed(w, {"warp_decode": "lp.warp_decode", "no_such_step": "lp.nothing"}) == ["warp_decode"]
    assert timing.wrap_timed(w, {"warp_decode": "lp.warp_decode"}) == []
    assert timing.wrap_timed(None, {"x": "y"}) == []
    t = timing.StageTimer()
    with timing.active(t):
        assert w.warp_decode(3) == 6
    assert t.calls == {"lp.warp_decode": 1}


def test_flags_defaults_updates_and_errors(monkeypatch):
    flags.reset()
    assert flags.snapshot() == {"fp16": True, "source_cache": True, "fast_prep": True, "fast_detect": True, "nvenc": True, "mux_copy": True, "overlap": True, "idle_lipsync": False, "avatar_prep": True, "vae_fast": False, "matte_cache": False, "gpu_pack": False, "frame_queue": False, "overlap_composite": False, "think_clips": True}
    assert flags.update({"fp16": False})["fp16"] is False and flags.get("fp16") is False
    with pytest.raises(KeyError):
        flags.update({"warp_speed": True})
    with pytest.raises(TypeError):
        flags.update({"fp16": "off"})
    assert flags.get("fp16") is False                    # a refused update changes nothing
    monkeypatch.setenv("LAB_NVENC", "0")
    flags.reset()
    assert flags.get("nvenc") is False and flags.get("fp16") is True
    monkeypatch.delenv("LAB_NVENC")
    flags.reset()


class TimedModels(FakeModels):
    """lipsync reports its own substages, the way the real MuseTalk wrapper does."""

    def lipsync(self, base, start_s, audio, out):
        with timing.stage("mt.detect"):
            time.sleep(0.02)
        with timing.stage("mt.unet"):
            time.sleep(0.02)
        timing.mark("first_frame")
        return super().lipsync(base, start_s, audio, out)


@pytest.fixture()
def lab(tmp_path):
    flags.reset()
    app = create_app(TimedModels(), SessionStore(tmp_path / "sessions"), TOKEN, sentence_timeout=30.0)
    with TestClient(app) as c:
        yield c


def test_flags_route_reads_and_flips_flags_and_needs_the_token(lab):
    assert lab.get("/flags", headers=AUTH).json()["fp16"] is True
    assert lab.post("/flags", json={"fp16": False}, headers=AUTH).json()["fp16"] is False
    assert lab.post("/flags", json={"nope": True}, headers=AUTH).status_code == 400
    assert lab.post("/flags", json={"fp16": 1}, headers=AUTH).status_code == 400
    assert lab.get("/flags").status_code == 401 and lab.post("/flags", json={}).status_code == 401
    flags.reset()


def test_every_request_prints_one_timing_line_with_substages_and_marks(lab, capsys):
    sid, _ = ready(lab)
    lab.post("/speak", json={"session_id": sid, "timeline": "as_is", "sentences": ["You slept too little."], "request_id": "bench-1"}, headers=AUTH)
    time.sleep(0.4)
    out = capsys.readouterr().out
    rep = benchmark.parse_timing(out, sid[:6], "bench-1")
    assert rep is not None and rep["state"] == "done"
    assert rep["sub"]["mt.detect"] >= 0.02 and rep["sub"]["mt.unet"] >= 0.02
    assert {"first_audio", "first_frame", "clip_ready"} <= set(rep["marks"])
    assert rep["marks"]["first_audio"] <= rep["marks"]["first_frame"] <= rep["total"]
    assert "lipsync" in rep["stages"] and rep["flags"]["fp16"] is True        # stages under 5 ms are left out of the report
    assert "You slept too little" not in out                        # never the text


def test_benchmark_parses_its_request_and_builds_the_table():
    report = {"state": "done", "total": 40.0, "stages": {"tts": 12.0, "age_voice": 0.5, "motion": 9.0, "lipsync": 15.0, "composite": 3.0},
              "sub": {"tts.generate": 11.5, "lp.execute": 8.0, "lp.warp_decode": 3.0, "mt.detect": 12.0, "mt.unet": 1.5, "comp.encode": 2.0},
              "calls": {"mt.detect": 90}, "marks": {"first_audio": 12.8, "first_frame": 33.0, "clip_ready": 40.0}, "vram_peak_gb": 9.1,
              "flags": {"fp16": True}}
    log = "noise\n[speak] abc123 other-1 as_is timing {\"state\": \"cancelled\"}\n[speak] abc123 bench-9 as_is timing " + json.dumps(report) + "\n"
    assert benchmark.parse_timing(log, "abc123", "bench-9") == report
    assert benchmark.parse_timing(log, "abc123", "missing") is None
    assert benchmark.detect_share(report) == pytest.approx(0.3)
    text = benchmark.table(report, 40.2, 40.5)
    assert "tts.generate" in text and "mt.detect" in text and "x90" in text
    assert "face detection is 30 % of the line" in text and "first_frame 33.0 s" in text

