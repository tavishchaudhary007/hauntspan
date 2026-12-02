"""Spec lab-call-speed SP-3 (task 3): LivePortrait's per-source-image work once per face (fakes shaped like LivePortrait's objects)."""
import types

import numpy as np
import pytest
from fastapi.testclient import TestClient

import source_cache as sc
import timing
from cache import SessionStore
from server import create_app
from test_server import AUTH, TOKEN, FakeModels, ready


class Tensor:
    """What matters of a torch tensor here: it can be cloned, and an in-place change shows on the object."""

    def __init__(self, v):
        self.v = list(v)

    def clone(self):
        return Tensor(self.v)


class Cropper:
    crop_cfg = "cfg"

    def __init__(self):
        self.calls = 0

    def crop_source_image(self, img, cfg):
        self.calls += 1
        return {"img_crop_256x256": img[:2, :2], "lmk_crop": [1, 2], "M_c2o": np.eye(3) + float(img.sum()) * 1e-3}


class Wrapper:
    def __init__(self):
        self.calls = {"prep": 0, "kp": 0, "feat": 0}

    def prepare_source(self, img):
        self.calls["prep"] += 1
        return Tensor(img.flatten()[:4])

    def get_kp_info(self, x, **kwargs):
        self.calls["kp"] += 1
        return {"kp": Tensor(x.v), "exp": Tensor([0, 0]), "scale": 1.0}

    def extract_feature_3d(self, x):
        self.calls["feat"] += 1
        return Tensor(x.v)


class Pipeline:
    def __init__(self):
        self.cropper, self.live_portrait_wrapper = Cropper(), Wrapper()


def lpp_module():
    m = types.SimpleNamespace(pasteback_calls=0)

    def prepare_paste_back(mask, M, dsize=None):
        m.pasteback_calls += 1
        return np.ones(dsize[::-1], dtype=np.float32)

    m.prepare_paste_back = prepare_paste_back
    return m


def one_line(p, mod, img):
    """What LivePortrait's execute does with the source image of one line."""
    info = p.cropper.crop_source_image(img, p.cropper.crop_cfg)
    i_s = p.live_portrait_wrapper.prepare_source(info["img_crop_256x256"])
    kp = p.live_portrait_wrapper.get_kp_info(i_s)
    feat = p.live_portrait_wrapper.extract_feature_3d(i_s)
    mask = mod.prepare_paste_back(np.ones((4, 4)), info["M_c2o"], dsize=(img.shape[1], img.shape[0]))
    return info, i_s, kp, feat, mask


FACE_A = np.arange(48, dtype=np.uint8).reshape(4, 4, 3)
FACE_B = (FACE_A + 3).astype(np.uint8)


def test_the_same_face_is_prepared_once_for_every_line_and_a_new_bucket_is_prepared_again():
    p, mod, on = Pipeline(), lpp_module(), [True]
    cache, done, missing = sc.install(p, mod, lambda: on[0])
    assert len(done) == 5 and missing == []
    for _ in range(3):                                      # three lines of one future in one bucket
        one_line(p, mod, FACE_A)
    assert p.cropper.calls == 1 and p.live_portrait_wrapper.calls == {"prep": 1, "kp": 1, "feat": 1} and mod.pasteback_calls == 1
    one_line(p, mod, FACE_B)                                # a new bucket has another face: everything again, once
    one_line(p, mod, FACE_B)
    assert p.cropper.calls == 2 and p.live_portrait_wrapper.calls == {"prep": 2, "kp": 2, "feat": 2} and mod.pasteback_calls == 2
    assert cache.stats()["hits"]["crop"] == 3 and cache.stats()["misses"]["crop"] == 2


def test_a_hit_gives_the_same_values_as_computing_and_changes_to_a_copy_do_not_leak():
    p, mod, on = Pipeline(), lpp_module(), [True]
    sc.install(p, mod, lambda: on[0])
    info1, i_s1, kp1, feat1, mask1 = one_line(p, mod, FACE_A)
    kp1["exp"].v[0] = 99                                    # LivePortrait changes some of what it gets in place
    info1["lmk_crop"] = "changed"
    info2, i_s2, kp2, feat2, mask2 = one_line(p, mod, FACE_A)
    assert kp2["exp"].v == [0, 0] and info2["lmk_crop"] == [1, 2]
    assert i_s2 is i_s1 and feat2 is feat1 and mask2 is mask1      # read-only results are handed back as they are


def test_with_the_flag_off_every_call_runs_the_original_as_today():
    p, mod, on = Pipeline(), lpp_module(), [False]
    cache, _, _ = sc.install(p, mod, lambda: on[0])
    for _ in range(3):
        one_line(p, mod, FACE_A)
    assert p.cropper.calls == 3 and p.live_portrait_wrapper.calls == {"prep": 3, "kp": 3, "feat": 3} and mod.pasteback_calls == 3
    assert cache.stats()["entries"] == 0
    on[0] = True                                            # the flag is read on every call
    one_line(p, mod, FACE_A)
    one_line(p, mod, FACE_A)
    assert p.cropper.calls == 4


def test_names_the_pinned_commit_lacks_are_skipped_and_reported_and_nothing_is_wrapped_twice():
    p = types.SimpleNamespace(cropper=Cropper(), live_portrait_wrapper=types.SimpleNamespace())     # a wrapper with none of the steps
    cache, done, missing = sc.install(p, None, lambda: True)
    assert done == ["cropper.crop_source_image"]
    assert "wrapper.get_kp_info" in missing and "pipeline.prepare_paste_back" in missing
    again, done2, _ = sc.install(p, None, lambda: True)
    assert done2 == []                                      # already wrapped


def test_a_failed_crop_is_not_kept_and_the_lru_is_bounded():
    class NoFace:
        calls = 0

        def crop_source_image(self, img, cfg):
            self.calls += 1
            return None

    p = types.SimpleNamespace(cropper=NoFace(), live_portrait_wrapper=None)
    sc.install(p, None, lambda: True)
    p.cropper.crop_source_image(FACE_A, "c")
    p.cropper.crop_source_image(FACE_A, "c")
    assert p.cropper.calls == 2                              # None is never cached
    cache = sc.SourceCache(limit=3)
    obj = types.SimpleNamespace(f=lambda x: x + 1)
    cache.memoize(obj, "f", "f", lambda x: x)
    for i in range(10):
        obj.f(i)
    assert cache.stats()["entries"] == 3


def test_hits_show_up_in_the_request_timing_as_call_counts():
    p, mod = Pipeline(), lpp_module()
    sc.install(p, mod, lambda: True)
    one_line(p, mod, FACE_A)
    t = timing.StageTimer()
    with timing.active(t):
        one_line(p, mod, FACE_A)
    assert {"lp.cache_hit.crop", "lp.cache_hit.prep", "lp.cache_hit.kp", "lp.cache_hit.feat", "lp.cache_hit.pasteback_mask"} <= set(t.calls)


class CheckModels(FakeModels):
    def check_source_cache(self, face, track, workdir):
        assert face.name == "as_is_face.png" and workdir.is_dir() and track.n > 0
        return {"seconds": {"off": 1.0, "on_first": 1.0, "on_reused": 0.5}, "off_vs_on_reused": {"max_abs": 0}}


def test_selfcheck_route_runs_the_models_check_on_the_sessions_face(tmp_path):
    app = create_app(CheckModels(), SessionStore(tmp_path / "sessions"), TOKEN, sentence_timeout=30.0)
    with TestClient(app) as c:
        sid, _ = ready(c)
        r = c.post("/selfcheck", json={"session_id": sid, "timeline": "as_is", "name": "source_cache"}, headers=AUTH)
        assert r.status_code == 200 and r.json()["off_vs_on_reused"]["max_abs"] == 0
        assert not (tmp_path / "sessions" / sid / "selfcheck").exists()           # nothing left behind
        assert c.post("/selfcheck", json={"session_id": sid, "timeline": "as_is", "name": "nope"}, headers=AUTH).status_code == 400
        assert c.post("/selfcheck", json={"session_id": sid, "timeline": "sideways", "name": "source_cache"}, headers=AUTH).status_code == 409
        assert c.post("/selfcheck", json={"session_id": sid, "timeline": "as_is", "name": "source_cache"}).status_code == 401


def test_selfcheck_says_so_when_the_lab_has_no_such_check(tmp_path):
    app = create_app(FakeModels(), SessionStore(tmp_path / "sessions"), TOKEN, sentence_timeout=30.0)
    with TestClient(app) as c:
        sid, _ = ready(c)
        assert c.post("/selfcheck", json={"session_id": sid, "timeline": "as_is", "name": "source_cache"}, headers=AUTH).status_code == 501
