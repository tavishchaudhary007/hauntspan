"""Spec lab-call-speed SP-2 (task 6): the float16 rules and the audio numbers, on fakes (no torch)."""
import contextlib
import types

import numpy as np
import pytest
from fastapi.testclient import TestClient

import voice_fp16 as v16
import wavcheck
from cache import SessionStore
from server import create_app
from test_server import AUTH, TOKEN, FakeModels, ready


class Rig:
    """A fake Chatterbox: two wrapped parts called by generate, and an autocast that counts how often it is entered."""

    def __init__(self, enabled=True, parts=("t3", "s3gen"), broken_in_fp16=None, nan_in_fp16=False):
        self.entered = []
        self.gate = v16.Fp16Gate(self._autocast, lambda: enabled, parts)
        self.t3 = self.gate.wrap("t3", self._t3)
        self.s3gen = self.gate.wrap("s3gen", self._s3gen)
        self.broken, self.nan, self.calls = broken_in_fp16, nan_in_fp16, 0

    @contextlib.contextmanager
    def _autocast(self):
        self.entered.append("on")
        try:
            yield
        finally:
            self.entered.append("off")

    def _t3(self):
        self.calls += 1
        if self.gate.active and self.broken == "t3":
            raise RuntimeError("probability tensor contains inf or nan")
        return "tokens"

    def _s3gen(self, tokens):
        return np.array([0.1, float("nan") if (self.gate.active and self.nan) else 0.2, -0.1])

    def generate(self):
        return self.s3gen(self.t3())

    def speak(self):
        return self.gate.run(self.generate, lambda a: bool(np.isfinite(a).all()))


def test_with_the_flag_off_nothing_runs_under_autocast_exactly_as_today():
    r = Rig(enabled=False)
    out = r.speak()
    assert r.entered == [] and r.calls == 1 and r.gate.fallbacks == 0 and not r.gate.active
    assert np.isfinite(out).all()


def test_with_the_flag_on_both_heavy_parts_run_under_float16_autocast_and_it_is_off_again_after():
    r = Rig()
    r.speak()
    assert r.entered == ["on", "off", "on", "off"] and r.gate.fallbacks == 0 and not r.gate.active
    r.entered.clear()
    r.gate.active = False
    r.generate()                                            # outside a float16 line (e.g. warm-up code paths): plain
    assert r.entered == []


def test_only_the_chosen_parts_are_float16():
    r = Rig(parts=("t3",))
    r.speak()
    assert r.entered == ["on", "off"]                       # T3 only
    none = Rig(parts=())
    none.speak()
    assert none.entered == [] and none.calls == 1           # nothing to run in float16: a plain call


def test_an_error_in_float16_reruns_that_line_in_float32_and_counts_it(capsys):
    r = Rig(broken_in_fp16="t3")
    out = r.speak()
    assert np.isfinite(out).all() and r.calls == 2          # the float16 try, then the float32 line
    assert r.gate.fallbacks == 1 and r.gate.last_reason == "RuntimeError" and not r.gate.active
    assert "fell back to float32" in capsys.readouterr().out
    r.speak()                                               # the next line tries float16 again
    assert r.gate.fallbacks == 2


def test_non_finite_audio_in_float16_also_falls_back_to_float32():
    r = Rig(nan_in_fp16=True)
    out = r.speak()
    assert np.isfinite(out).all() and r.gate.last_reason == "non-finite audio"


def test_a_float32_failure_is_not_hidden():
    r = Rig(enabled=False)
    r.generate = lambda: (_ for _ in ()).throw(ValueError("a real bug"))
    with pytest.raises(ValueError):
        r.speak()


def test_an_fp32_island_runs_in_float32_with_its_inputs_cast_up_inside_autocast():
    log = []

    @contextlib.contextmanager
    def off():
        log.append("autocast off")
        yield

    def forward(x, scale=1):
        log.append(f"forward {x} {scale}")
        return x

    island = v16.make_island(forward, off, lambda a: f"float({a})" if isinstance(a, int) else a)
    assert island(3, scale=2) == "float(3)"
    assert log[0] == "autocast off" and "forward float(3) float(2)" in log[1]


def test_dotted_names_resolve_and_a_missing_one_is_none():
    root = types.SimpleNamespace(s3gen=types.SimpleNamespace(mel2wav="vocoder"))
    assert v16.resolve(root, "s3gen.mel2wav") == "vocoder"
    assert v16.resolve(root, "s3gen.nothing") is None and v16.resolve(root, "t3.x") is None
    assert v16.parse_islands(" s3gen.mel2wav, ,t3.tfmr ") == ["s3gen.mel2wav", "t3.tfmr"] and v16.parse_islands(None) == []


# ---------------------------------------------------------------- audio numbers

def tone(sr=24000, secs=1.0, hz=220.0, amp=0.3):
    t = np.arange(int(sr * secs)) / sr
    return amp * np.sin(2 * np.pi * hz * t)


def test_measure_reports_nan_clipping_and_clicks():
    clean = wavcheck.measure(tone(), 24000)
    assert clean["nonfinite"] == 0 and clean["seconds"] == 1.0 and clean["clipped_fraction"] == 0.0 and clean["click_score"] < 0.5
    bad = tone()
    bad[5000] = float("nan")
    assert wavcheck.measure(bad, 24000)["nonfinite"] == 1
    clicky = tone()
    clicky[8000] += 0.9                                      # one sample jumps: a click
    assert wavcheck.measure(clicky, 24000)["click_score"] > 10 * clean["click_score"]
    assert wavcheck.measure(np.clip(tone(amp=3.0), -1, 1), 24000)["clipped_fraction"] > 0.1


def voiced(f0, top, seed, amp=0.3, sr=24000, secs=1.0):
    """A speech-like signal: harmonics of f0 up to [top] Hz, falling with frequency, over a noise floor (a pure tone has empty bins)."""
    t = np.arange(int(sr * secs)) / sr
    x = sum((1.0 / (k + 1)) * np.sin(2 * np.pi * f0 * (k + 1) * t) for k in range(int(top // f0)))
    return amp * x / np.abs(x).max() + 0.01 * np.random.default_rng(seed).standard_normal(len(t))


def test_spectral_distance_is_zero_for_the_same_sound_and_grows_with_difference():
    a = voiced(120, 3000, 1)
    assert wavcheck.spectral_distance(a, a) == 0.0
    near = wavcheck.spectral_distance(a, voiced(120, 3000, 2, amp=0.28))       # the same voice, another take
    far = wavcheck.spectral_distance(a, voiced(300, 7000, 3))                  # another voice
    assert near < far and far > 3 * near
    assert wavcheck.spectral_distance(a, voiced(120, 3000, 4, secs=0.6)) < far  # length does not decide it


# ---------------------------------------------------------------- the self-check route hands the session's voice over

class VoiceCheck(FakeModels):
    def check_fp16(self, face, track, workdir, voice):
        assert voice is not None and workdir.is_dir()
        return {"variants": {"fp32": {"seconds": 3.0}, "fp16_all": {"seconds": 1.5}}}


def test_selfcheck_fp16_passes_the_sessions_voice(tmp_path):
    app = create_app(VoiceCheck(), SessionStore(tmp_path / "sessions"), TOKEN, sentence_timeout=30.0)
    with TestClient(app) as c:
        sid, _ = ready(c)
        r = c.post("/selfcheck", json={"session_id": sid, "timeline": "as_is", "name": "fp16"}, headers=AUTH)
        assert r.status_code == 200 and r.json()["variants"]["fp16_all"]["seconds"] == 1.5
