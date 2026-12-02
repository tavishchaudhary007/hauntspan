"""Spec real-call-realism RR-1 (aged voice) and RR-2 (idle life), CPU only. Needs praat-parselmouth and pyloudnorm."""
import sys
from pathlib import Path

import numpy as np
import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
pytest.importorskip("parselmouth")
pytest.importorskip("pyloudnorm")

import aged_voice as av  # noqa: E402
import composite  # noqa: E402
import life  # noqa: E402
import motion  # noqa: E402

SR = 24_000


def synth_voice(seconds=2.0, f0=120.0, pause=(0.9, 1.3)):
    """Harmonic tone with a slow loudness swell and a silent pause."""
    t = np.arange(int(SR * seconds)) / SR
    x = sum(np.sin(2 * np.pi * f0 * k * t) / k for k in range(1, 8))
    x *= 0.3 * (0.6 + 0.4 * np.sin(2 * np.pi * 2.5 * t) ** 2)
    x[int(pause[0] * SR):int(pause[1] * SR)] = 0.0
    return x


# ---------------------------------------------------------------- RR-1

def test_strength_is_clamped():
    assert av.strength(30, 30) == 0 and av.strength(20, 30) == 0
    assert av.strength(55, 30) == pytest.approx(0.5)
    assert av.strength(100, 30) == 1.0


def test_settings_ranges_and_low_voices_get_less():
    hi = av.settings(80, 30, 220.0, seed=1)
    lo = av.settings(80, 30, 90.0, seed=1)
    assert hi.strength == lo.strength == 1.0
    assert hi.semitones == pytest.approx(2.5) and lo.semitones == pytest.approx(1.0)
    assert lo.semitones < av.settings(80, 30, 150.0).semitones < hi.semitones
    assert hi.formant_ratio == pytest.approx(0.95) and hi.tempo == pytest.approx(0.90)
    assert hi.pause_stretch == pytest.approx(0.40)
    assert 4.0 <= hi.tremor_hz <= 6.0 and 0.005 <= hi.tremor_depth <= 0.015
    assert hi.breath_db == -32 and hi.shelf_db == -2 and hi.shelf_hz == 8000 and hi.lufs == -16
    half = av.settings(55, 30, 220.0)
    assert half.semitones == pytest.approx(1.25) and half.tempo == pytest.approx(0.95)
    assert av.settings(30, 30, 220.0).semitones == 0


def test_pauses_are_found_and_stretched_within_limits():
    x = synth_voice()
    assert len(av.find_pauses(x, SR)) == 1
    y, added = av.stretch_pauses(x, SR, 1.0)
    assert added == pytest.approx(0.4 * 0.4, abs=0.01)           # 400 ms pause grows by 40%
    assert len(y) == len(x) + int(round(added * SR))
    long = np.concatenate([synth_voice(1.0, pause=(0, 0)), np.zeros(SR * 2), synth_voice(1.0, pause=(0, 0))])
    assert av.stretch_pauses(long, SR, 1.0)[1] == pytest.approx(0.25, abs=0.01)   # 40% of 2 s, capped at +250 ms


def test_shape_pitch_lowers_and_wobbles_on_vowels_only():
    t = np.linspace(0, 1, 100)
    f = np.full(100, 200.0)
    out = av.shape_pitch(t, f, 12.0, 5.0, 0.01, np.ones(100))
    assert out.mean() == pytest.approx(100.0, rel=0.01) and out.std() > 0.1
    flat = av.shape_pitch(t, f, 12.0, 5.0, 0.01, np.zeros(100))
    assert np.allclose(flat, 100.0)


def test_age_voice_output_format_duration_and_loudness(tmp_path):
    src = tmp_path / "in.wav"
    av.write_wav(src, synth_voice(), SR)
    out = tmp_path / "out.wav"
    st = av.age_voice(src, out, looks=80, real=30, seed=3)
    y, sr = av.read_wav(out)
    from scipy.io import wavfile
    rate, raw = wavfile.read(str(out))
    assert rate == 24_000 and raw.ndim == 1                       # 24 kHz mono
    want = av.expected_duration(2.0, st)
    assert abs(len(y) / sr - want) / want < 0.05
    import pyloudnorm as pyln
    assert pyln.Meter(sr).integrated_loudness(y) == pytest.approx(-16.0, abs=1.0)
    assert st.pause_added_s > 0 and st.semitones > 0


def test_age_voice_strength_zero_keeps_duration(tmp_path):
    src = tmp_path / "in.wav"
    av.write_wav(src, synth_voice(), SR)
    out = tmp_path / "out.wav"
    st = av.age_voice(src, out, looks=30, real=40, seed=3)
    y, sr = av.read_wav(out)
    assert st.strength == 0 and abs(len(y) / sr - 2.0) / 2.0 < 0.05


# ---------------------------------------------------------------- RR-2

def rng(seed=0):
    return np.random.default_rng(seed)


def test_periodic_noise_wraps():
    v = life.periodic_noise(200, 4, rng(1), extra=1)
    assert abs(v[200] - v[0]) < 1e-9 and np.abs(v).max() <= 1.0


@pytest.mark.parametrize("strength", [0.0, 1.0])
def test_loop_track_seam_matches_frame_zero_on_every_channel(strength):
    tr = life.track(8.0, 25, seed=7, strength=strength, loop=True)
    assert tr.n == 200
    for ch in ("yaw", "pitch", "roll", "eye", "brow", "breath"):
        assert abs(tr.closing[ch] - getattr(tr, ch)[0]) < 1e-6, ch
        # and no jump from the last frame to the closing one beyond normal frame-to-frame change
        assert abs(tr.closing[ch] - getattr(tr, ch)[-1]) < 0.35, ch


def test_loop_breath_is_whole_cycles_every_four_seconds():
    for s in (0.0, 1.0):
        tr = life.track(8.0, 25, seed=1, strength=s, loop=True)
        assert tr.breath_period_s == pytest.approx(4.0)
        assert 0.003 - 1e-9 <= tr.breath.max() <= 0.005 + 1e-9 and tr.breath.min() >= 0


def test_speech_breath_is_slower_when_older():
    assert life.track(10, 25, 1, 1.0).breath_period_s > life.track(10, 25, 1, 0.0).breath_period_s


@pytest.mark.parametrize("seed", range(6))
def test_head_stays_within_bounds_even_with_nods(seed):
    peaks = [0.5, 3.0, 5.5, 8.0, 10.5]
    tr = life.track(12.0, 25, seed, 0.0, peaks=peaks)
    assert np.abs(tr.yaw).max() <= 2.0 and np.abs(tr.pitch).max() <= 2.0 and np.abs(tr.roll).max() <= 1.0


@pytest.mark.parametrize("seed", range(8))
def test_blink_spacing_length_and_peak_avoidance(seed):
    peaks = [1.2, 4.0, 7.7, 9.9, 15.0, 22.5]
    ev = life.blinks(40.0, rng(seed), avoid=peaks)
    assert len(ev) >= 4
    for (a, la, da), (b, lb, db) in zip(ev, ev[1:]):
        assert b - a >= 2.5 - 1e-9
    for start, length, double in ev:
        assert 0.12 <= length <= 0.18
        end = start + (2 * length + life.BLINK_DOUBLE_GAP_S if double else length)
        assert not any(start - 0.15 < p < end + 0.15 for p in peaks)


def test_blinks_in_a_loop_never_cross_the_end():
    for seed in range(10):
        for start, length, double in life.blinks(8.0, rng(seed), loop=True):
            assert start + (2 * length + 0.08 if double else length) <= 8.0 - 0.3 + 1e-9


def test_eye_closes_during_a_blink_and_is_open_otherwise():
    tr = life.track(20.0, 25, seed=2)
    assert tr.eye.min() < 0.05 and tr.eye.max() == 1.0 and 0.0 <= tr.eye.min()
    start = tr.blink_events[0][0]
    assert tr.eye[int((start - 0.05) * 25)] == 1.0


def test_nods_are_two_seconds_apart():
    got = life.nods([0.5, 1.0, 2.4, 2.6, 4.6, 4.7, 7.0])
    assert got == [0.5, 2.6, 4.6, 7.0] or all(b - a >= 2.0 for a, b in zip(got, got[1:]))
    assert all(b - a >= 2.0 for a, b in zip(got, got[1:]))
    tr = life.track(10.0, 25, 1, 0.0, peaks=[1.0, 1.5, 2.0, 3.2, 3.5, 6.0])
    assert all(b - a >= 2.0 for a, b in zip(tr.nod_times, tr.nod_times[1:]))


def test_nod_moves_the_head_at_the_peak():
    quiet = life.track(6.0, 25, 5, 0.0)
    nodding = life.track(6.0, 25, 5, 0.0, peaks=[3.0])
    i = int(3.0 * 25)
    assert nodding.pitch[i] - quiet.pitch[i] == pytest.approx(life.NOD_DEG, abs=0.05)


def test_brow_only_on_questions():
    assert life.track(4.0, 25, 3, 0.0, question=False).brow.max() == 0
    q = life.track(4.0, 25, 3, 0.0, question=True)
    assert q.brow.max() == pytest.approx(1.0, abs=0.01) and q.brow[0] == 0 and q.brow[-1] == 0


def test_same_seed_same_track_and_different_seed_differs():
    a = life.track(6.0, 25, 11, 0.5, peaks=[1.0, 4.0], question=True)
    b = life.track(6.0, 25, 11, 0.5, peaks=[1.0, 4.0], question=True)
    c = life.track(6.0, 25, 12, 0.5, peaks=[1.0, 4.0], question=True)
    for ch in ("yaw", "pitch", "roll", "eye", "brow", "breath"):
        assert np.array_equal(getattr(a, ch), getattr(b, ch))
    assert not np.array_equal(a.yaw, c.yaw)


def test_energy_peaks_find_syllables_apart():
    t = np.arange(SR * 3) / SR
    env = sum(np.exp(-((t - c) ** 2) / (2 * 0.04 ** 2)) for c in (0.5, 1.2, 2.2))
    x = env * np.sin(2 * np.pi * 200 * t)
    got = life.energy_peaks(x, SR)
    assert all(any(abs(g - c) < 0.1 for g in got) for c in (0.5, 1.2, 2.2))
    assert all(b - a >= 0.25 for a, b in zip(got, got[1:]))


# ---------------------------------------------------------------- motion template and breathing

def test_template_matches_what_liveportrait_loads():
    tr = life.track(2.0, 25, 4, 0.3, question=True)
    tpl = motion.build_template(tr, 0.35)
    assert tpl["n_frames"] == tr.n == len(tpl["motion"]) == len(tpl["c_eyes_lst"]) == len(tpl["c_lip_lst"])
    m = tpl["motion"][10]
    shapes = {k: v.shape for k, v in m.items()}
    assert shapes == {"scale": (1, 1), "R": (1, 3, 3), "exp": (1, 21, 3), "t": (1, 3), "kp": (1, 21, 3), "x_s": (1, 21, 3)}
    assert all(v.dtype == np.float32 for v in m.values())
    assert tpl["c_eyes_lst"][0].shape == (1, 2) and tpl["c_lip_lst"][0].shape == (1, 1)
    assert tpl["c_eyes_lst"][0].dtype == np.float32
    assert tpl["output_fps"] == 25


def test_template_rotation_is_a_rotation_and_brow_only_moves_brow_points():
    tr = life.track(2.0, 25, 4, 0.0, question=True)
    tpl = motion.build_template(tr, 0.35)
    R = tpl["motion"][20]["R"][0]
    assert np.allclose(R @ R.T, np.eye(3), atol=1e-5)
    assert np.allclose(motion.rotation_matrices([0], [0], [0])[0], np.eye(3))
    peak = int(np.argmax(tr.brow))
    exp = tpl["motion"][peak]["exp"][0]
    moved = {i for i in range(21) if np.abs(exp[i]).max() > 0}
    assert moved == set(motion.BROW_KEYPOINTS)
    assert np.abs(tpl["motion"][0]["exp"]).max() == 0


def test_eye_ratio_follows_the_track():
    tr = life.track(10.0, 25, 2, 0.0)
    tpl = motion.build_template(tr, 0.4)
    i = int(np.argmin(tr.eye))
    assert tpl["c_eyes_lst"][i][0, 0] == pytest.approx(0.4 * tr.eye[i], abs=1e-6)
    assert tpl["c_eyes_lst"][0][0, 0] == pytest.approx(0.4, abs=1e-6)


def test_breath_stretch_keeps_the_bottom_row_fixed():
    rs = np.random.default_rng(0)
    img = rs.integers(0, 255, (120, 80, 3), dtype=np.uint8)
    out = composite.stretch_bottom(img, 0.005)
    assert out.shape == img.shape and np.array_equal(out[-1], img[-1])
    assert not np.array_equal(out[10], img[10])                   # the rest moved
    assert composite.stretch_bottom(img, 0.0) is img
    m = np.zeros((120, 80), np.float32)
    m[60:, :] = 1
    assert composite.stretch_bottom(m, 0.01)[-1].min() == 1.0


def test_composite_accepts_breath_argument():
    import inspect
    assert "breath" in inspect.signature(composite.Compositor.composite).parameters


# ---------------------------------------------------------------- server wiring (fake models that have the new methods)

import json  # noqa: E402

from fastapi.testclient import TestClient  # noqa: E402

from cache import SessionStore  # noqa: E402
from server import create_app  # noqa: E402
from test_server import AUTH, TOKEN, FakeModels, ready  # noqa: E402


class LifeModels(FakeModels):
    """FakeModels plus the RR-1 / RR-2 methods; tts writes a real WAV so peaks can be read."""

    def __init__(self, fail_track=False):
        super().__init__()
        self.fail_track, self.breaths, self.tracks = fail_track, [], []

    def tts(self, text, voice, timeline, out):
        self.calls.append(f"tts:{timeline}")
        av.write_wav(out, synth_voice(), SR)
        return out

    def age_voice(self, src, out, looks, real, seed):
        self.calls.append(f"age_voice:{looks}:{real}")
        av.write_wav(out, synth_voice(), SR)
        return {"strength": av.strength(looks, real)}

    def animate_track(self, face, track, out):
        if self.fail_track:
            raise RuntimeError("no gpu")
        self.tracks.append(track)
        return self._w(out, f"track:{track.n}")

    def composite(self, person, audio, out, breath=None):
        self.breaths.append(breath)
        return self._w(out, f"comp:{person.name}")


def make_lab(tmp_path, models):
    app = create_app(models, SessionStore(tmp_path / "sessions"), TOKEN, sentence_timeout=5.0)
    return TestClient(app)


def speak(c, sid, text):
    r = c.post("/speak", json={"session_id": sid, "timeline": "as_is", "sentences": [text]}, headers=AUTH)
    return [json.loads(x) for x in r.text.splitlines() if x]


def test_server_ages_the_voice_and_drives_motion_from_a_track(tmp_path):
    models = LifeModels()
    with make_lab(tmp_path, models) as c:
        sid, status = ready(c)
        assert status["done"] and status["error"] is None
        loops = [t for t in models.tracks if t.loop]
        assert len(loops) == 2 and all(t.n == 200 for t in loops)           # 8 s at 25 fps, one per future
        assert models.calls.count("animate:10.0:declining") + models.calls.count("animate:10.0:healthy") == 2   # base kept
        calls_before = len(models.calls)
        out = speak(c, sid, "Do you remember?")
        assert out[0]["url"] and out[0]["lipsync"] and out[-1] == {"done": True}
        new = models.calls[calls_before:]
        assert "tts:healthy" in new and any(x.startswith("age_voice:73.0:33.0") for x in new)
        line = models.tracks[-1]
        assert not line.loop and line.brow.max() > 0 and line.breath.max() > 0   # a question: brows
        assert models.breaths[-1] is not None
        meta = json.loads((tmp_path / "sessions" / sid / "call_meta.json").read_text())
        assert "as_is" in meta["age_voice"] and "as_is" in meta["idle_life"] and meta["idle_life"]["fixed"]["loop"] is True


def test_server_falls_back_to_the_old_path_when_the_track_fails(tmp_path, capsys):
    models = LifeModels(fail_track=True)
    with make_lab(tmp_path, models) as c:
        sid, status = ready(c)
        assert status["done"] and status["error"] is None                    # setup never fails because of idle life
        out = speak(c, sid, "Hello there.")
        assert out[0]["url"]
        assert any(x.startswith("lip:") for x in models.calls)               # the old base + cursor lip sync ran
    assert "[idle-life] fallback:" in capsys.readouterr().out


def test_age_voice_off_keeps_the_old_shift(tmp_path, monkeypatch):
    monkeypatch.setenv("AGE_VOICE", "0")
    monkeypatch.setenv("IDLE_LIFE", "0")
    models = LifeModels()
    with make_lab(tmp_path, models) as c:
        sid, _ = ready(c)
        speak(c, sid, "Hello there.")
    assert not any(x.startswith("age_voice") for x in models.calls) and "tts:declining" in models.calls
    assert models.tracks == []
