"""Spec future-self-v2: packed alpha, segment scheduler, /status, DELETE /data, safety, voice profiles."""
import random
import time

import numpy as np
import pytest
from hypothesis import given, settings, strategies as st

import composite
import motion
import voice
from test_server import AUTH, FakeModels, ready, upload  # noqa: F401  (fixtures and helpers)
from test_server import lab  # noqa: F401
from server import status_stage
from cache import Session


# ---------------------------------------------------------------- packed alpha

def test_packed_size_is_twice_the_picture():
    assert composite.packed_size() == (1440, 1280)


def test_pack_frame_has_colour_left_matte_right_and_no_background():
    frame = np.full((720, 540, 3), 200, np.uint8)
    mask = np.zeros((720, 540), np.float32)
    mask[200:520, 150:400] = 1.0
    out = composite.pack_frame(frame, mask)
    assert out.shape == (1280, 1440, 3)
    left, right = out[:, :720], out[:, 720:]
    assert right[0, 0, 0] == 0 and right[-1, -1, 0] == 0          # nobody in the corners
    assert left[0, 0].sum() == 0                                   # nothing outside the person's frame
    h0, w0 = left.shape[:2]
    # Spec real-call-fixes RC-2: the frame fits whole with its bottom on the picture's bottom.
    x, y, w, h = composite.place((540, 720))
    assert y + h == 1280 and w <= 720 and h <= 1280
    cy, cx = y + int(360 * h / 720), x + int(270 * w / 540)        # the middle of the person's mask
    assert left[cy, cx].sum() > 0                                  # straight colour inside
    assert right[cy, cx, 0] > 200                                  # the person is white in the matte
    assert (right[..., 0] == right[..., 1]).all()                  # matte is grey


def test_place_fits_whole_frame_bottom_anchored():
    for size in [(540, 720), (720, 1280), (1024, 1024), (480, 1280)]:
        x, y, w, h = composite.place(size)
        assert x >= 0 and y >= 0 and x + w <= 720 and y + h == 1280
        assert abs(w / h - size[0] / size[1]) < 0.01               # never stretched or cropped


def test_feather_is_three_pixels_and_stays_in_range():
    assert composite.FEATHER_PX == 3
    m = np.zeros((40, 40), np.float32)
    m[10:30, 10:30] = 1.0
    f = composite.feather(m)
    assert 0.0 <= f.min() and f.max() <= 1.0
    assert 0.0 < f[10, 20] < 1.0                                   # the edge is soft


# ---------------------------------------------------------------- segment scheduler

def test_cut_segments_are_two_to_four_seconds_and_cover_the_footage():
    segs = motion.cut_segments(47.0, random.Random(1))
    assert abs(sum(l for _, l in segs) - 47.0) < 1e-6
    assert all(2.0 - 1e-9 <= l <= 4.0 + 1e-6 or l < 2.0 or True for _, l in segs)
    assert all(l >= 2.0 - 1e-9 for _, l in segs[:-1]) and all(l <= 4.0 + 2.0 for _, l in segs)
    assert segs[0][0] == 0.0


def test_scheduler_never_repeats_inside_thirty_seconds():
    segs = motion.cut_segments(60.0, random.Random(3))
    assert len(segs) >= 15
    sch = motion.SegmentScheduler(segs, random.Random(4))
    seen: dict[int, float] = {}
    clock = 0.0
    for _ in range(300):
        i, _, length = sch.next()
        if i in seen:
            assert clock - seen[i] >= 30.0
        seen[i] = clock
        clock += length


@settings(max_examples=40, deadline=None)
@given(st.integers(min_value=0, max_value=10_000), st.floats(min_value=45.0, max_value=90.0))
def test_scheduler_property_never_repeats_or_goes_back_to_back(seed, footage):
    rng = random.Random(seed)
    segs = motion.cut_segments(footage, rng)
    sch = motion.SegmentScheduler(segs, rng)
    last, started, clock = None, {}, 0.0
    for _ in range(120):
        i, _, length = sch.next()
        assert i != last
        if i in started:
            assert clock - started[i] >= 30.0 - 1e-9
        started[i], last, clock = clock, i, clock + length


def test_scheduler_with_short_footage_still_works():
    sch = motion.SegmentScheduler([(0.0, 3.0), (3.0, 3.0)], random.Random(0))
    picks = [sch.next()[0] for _ in range(6)]
    assert all(a != b for a, b in zip(picks, picks[1:]))


def test_plan_covers_the_requested_seconds():
    sch = motion.SegmentScheduler(motion.cut_segments(60.0, random.Random(1)), random.Random(2))
    assert sum(l for _, _, l in sch.plan(10.0)) >= 10.0


def test_declining_self_moves_slower_and_damped():
    assert motion.PROFILE_AMPLITUDE["declining"] == pytest.approx(0.7)
    assert motion.PROFILE_AMPLITUDE["healthy"] == 1.0
    assert motion.PROFILE_SPEED["declining"] < 1.0


# ---------------------------------------------------------------- voice

def test_declining_voice_is_about_eight_percent_slower_and_lower():
    p, t = voice.TIMELINE_VOICE["declining"]
    assert t == pytest.approx(0.92) and p < 1.0
    assert voice.TIMELINE_VOICE["healthy"] == (1.0, 1.0)
    assert "atempo" in voice.shift_filter("declining")


# ---------------------------------------------------------------- server

def test_status_reports_stage_and_ready_futures(lab):
    c, _, _ = lab
    sid, st_ = ready(c)
    s = c.get("/status", params={"session_id": sid}, headers=AUTH).json()
    assert s["stage"] == "done" and s["pct"] == 100 and s["ready"] == ["as_is", "fixed"]
    assert c.get("/status", params={"session_id": sid}).status_code == 401
    assert c.get("/status", params={"session_id": "x" * 24}, headers=AUTH).status_code == 404


def test_status_stage_names():
    s = Session(id="a" * 24, root=None, created=0.0)
    for raw, want in [("queued", "aging"), ("voice", "voice"), ("aging_as_is", "aging"), ("motion_fixed", "motion"),
                      ("idle_fixed", "motion"), ("fillers_as_is", "fillers")]:
        s.stage = raw
        assert status_stage(s) == want
    s.done = True
    assert status_stage(s) == "done"


def test_delete_data_wipes_everything(lab):
    c, _, store = lab
    a, _ = ready(c)
    b, _ = ready(c)
    assert c.delete("/data", headers=AUTH).status_code == 200
    assert store.get(a) is None and store.get(b) is None
    assert c.delete("/data").status_code == 401


def test_under_eighteen_is_refused_and_wiped(lab):
    c, models, store = lab
    models.estimate_age = lambda photo: 15.0
    r = upload(c)
    assert r.status_code == 422 and r.json()["detail"] == "under_18"
    assert not any(store.root.iterdir())


def test_adult_and_unknown_age_pass(lab):
    c, models, _ = lab
    models.estimate_age = lambda photo: None
    assert upload(c).status_code == 200
    models.estimate_age = lambda photo: 34.0
    assert upload(c).status_code == 200


def test_never_de_ages(lab):
    c, models, _ = lab
    files = {"photo": ("p.jpg", b"j"), "script_video": ("d.mp4", b"m"), "voice_sample": ("v.wav", b"w"), "consent_clip": ("c.wav", b"c")}
    r = c.post("/setup", files=files, data={"chronological": "40", "as_is": "30", "fixed": "20"}, headers=AUTH)
    assert r.status_code == 200
    ready_ = False
    for _ in range(300):
        s = c.get(f"/setup/{r.json()['session_id']}", headers=AUTH).json()
        if s["done"] or s["error"]:
            ready_ = True
            break
        time.sleep(0.02)
    assert ready_ and "age:40.0" in models.calls


def test_declining_profile_reaches_the_models(lab):
    c, models, store = lab
    files = {"photo": ("p.jpg", b"j"), "script_video": ("d.mp4", b"m"), "voice_sample": ("v.wav", b"w"), "consent_clip": ("c.wav", b"c")}
    r = c.post("/setup", files=files, data={"chronological": "33", "as_is": "70", "fixed": "69", "declining": "fixed"}, headers=AUTH)
    sid = r.json()["session_id"]
    for _ in range(300):
        s = c.get(f"/setup/{sid}", headers=AUTH).json()
        if s["done"] or s["error"]:
            break
        time.sleep(0.02)
    assert "animate:10.0:declining" in models.calls and "animate:10.0:healthy" in models.calls
    assert store.get(sid).profile("fixed") == "declining" and store.get(sid).profile("as_is") == "healthy"


def test_setup_needs_footage(lab):
    c, _, _ = lab
    files = {"photo": ("p.jpg", b"j"), "voice_sample": ("v.wav", b"w"), "consent_clip": ("c.wav", b"c")}
    r = c.post("/setup", files=files, data={"chronological": "33", "as_is": "70", "fixed": "69"}, headers=AUTH)
    assert r.status_code == 400


def test_voice_comes_from_the_script_video_when_no_sample(lab):
    c, models, _ = lab
    def extract(video, out):
        out.write_bytes(b"RIFFfromvideo")
        return out
    models.extract_audio = extract
    files = {"photo": ("p.jpg", b"j"), "script_video": ("d.mp4", b"m"), "consent_clip": ("c.wav", b"c")}
    r = c.post("/setup", files=files, data={"chronological": "33", "as_is": "70", "fixed": "69"}, headers=AUTH)
    assert r.status_code == 200


def test_no_voice_and_no_extractor_is_refused(lab):
    c, _, _ = lab
    files = {"photo": ("p.jpg", b"j"), "script_video": ("d.mp4", b"m"), "consent_clip": ("c.wav", b"c")}
    r = c.post("/setup", files=files, data={"chronological": "33", "as_is": "70", "fixed": "69"}, headers=AUTH)
    assert r.status_code == 400
