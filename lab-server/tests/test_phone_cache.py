"""Spec lab-call-phone-cache: archive safety, voice_conds round trip, the session cache routes."""
import pickle
import zipfile

import numpy as np
import pytest

import archive


@pytest.mark.parametrize("name", ["../x.png", "a/b.png", "a\\b.png", "C:x.png", "/etc/passwd", ".hidden.png", "x.pkl",
                                  "x.py", "x.png.exe", "", "x" * 120 + ".png", "a..b.png"])
def test_bad_names_are_refused(name):
    with pytest.raises(archive.UnsafeFile):
        archive.safe_name(name)


@pytest.mark.parametrize("name", ["face.png", "idle.mp4", "voice_conds.safetensors", "filler_ah.wav", "prep.npz", "m.json"])
def test_plain_data_names_pass(name):
    assert archive.safe_name(name) == name


def test_oversize_upload_is_refused():
    with pytest.raises(archive.UnsafeFile):
        archive.check_upload("idle.mp4", archive.MAX_FILE + 1)


def _zip(path, entries):
    with zipfile.ZipFile(path, "w") as z:
        for name, data in entries:
            z.writestr(name, data)
    return path


def test_zip_with_traversal_or_unknown_type_writes_nothing(tmp_path):
    for bad in (["../evil.png"], ["sub/x.png"], ["x.pkl"]):
        z = _zip(tmp_path / "bad.zip", [("ok.png", b"1")] + [(n, b"2") for n in bad])
        dest = tmp_path / "out"
        with pytest.raises(archive.UnsafeFile):
            archive.safe_extract(z, dest)
        assert not (dest / "ok.png").exists()


def test_zip_of_plain_files_extracts_byte_identical(tmp_path):
    data = {"face.png": bytes(range(256)) * 10, "a.npz": b"PK\x03\x04npz"}
    z = _zip(tmp_path / "ok.zip", list(data.items()))
    out = archive.safe_extract(z, tmp_path / "out")
    assert {p.name: p.read_bytes() for p in out} == data


def test_pickled_arrays_are_never_loaded(tmp_path):
    p = tmp_path / "evil.npy"
    np.save(p, np.array([{"a": 1}], dtype=object), allow_pickle=True)
    with pytest.raises(ValueError):
        archive.load_npy(p)
    ok = tmp_path / "ok.npy"
    np.save(ok, np.arange(6, dtype=np.float16))
    assert np.array_equal(archive.load_npy(ok), np.arange(6, dtype=np.float16))
    raw = tmp_path / "raw.npy"
    raw.write_bytes(pickle.dumps({"x": 1}))
    with pytest.raises(Exception):
        archive.load_npy(raw)


# ---------------------------------------------------------------- voice_conds (task 2)

import voice_conds


def _parts():
    rng = np.random.default_rng(3)
    return {"t3": {"speaker_emb": rng.standard_normal((1, 256)).astype(np.float32), "clap_emb": None,
                   "cond_prompt_speech_tokens": rng.integers(0, 6561, (1, 150)).astype(np.int64),
                   "cond_prompt_speech_emb": None, "emotion_adv": np.full((1, 1, 1), 0.4, np.float32)},
            "gen": {"prompt_token": rng.integers(0, 6561, (1, 250)).astype(np.int64), "prompt_token_len": np.array([250]),
                    "prompt_feat": rng.standard_normal((1, 500, 80)).astype(np.float32), "prompt_feat_len": None,
                    "embedding": rng.standard_normal((1, 192)).astype(np.float32)}}


def test_voice_conds_round_trip_is_identical(tmp_path):
    a = _parts()
    p = voice_conds.dump(a, tmp_path / "voice_conds.safetensors")
    b = voice_conds.load(p)
    assert a.keys() == b.keys()
    for g in a:
        assert a[g].keys() == b[g].keys()
        for k, v in a[g].items():
            if v is None:
                assert b[g][k] is None
            else:
                assert v.dtype == b[g][k].dtype and np.array_equal(v, b[g][k])


def test_voice_conds_refuses_other_files_and_objects(tmp_path):
    bad = tmp_path / "x.safetensors"
    from safetensors.numpy import save_file
    save_file({"t3.x": np.zeros(2, np.float32)}, str(bad))
    with pytest.raises(ValueError):
        voice_conds.load(bad)
    with pytest.raises(TypeError):
        voice_conds.dump({"t3": {"x": object()}}, tmp_path / "y.safetensors")


# ---------------------------------------------------------------- the session cache routes (task 3)

import json
import time

from cache import SessionStore
from test_realism import LifeModels, make_lab
from test_server import AUTH

PNG = b"\x89PNG\r\n\x1a\n"
MP4 = b"\x00\x00\x00\x18ftypisom"
WAV = b"RIFF\x24\x00\x00\x00WAVEfmt "


class CacheModels(LifeModels):
    """Writes files with real signatures so the lab's upload checks accept what it built."""

    def __init__(self, looks_age=30.0):
        super().__init__()
        self.looks_age = looks_age

    def age(self, photo, chronological, target, out):
        self.calls.append(f"age:{target}")
        out.write_bytes(PNG + f"face:{target}".encode())
        return out

    def composite(self, person, audio, out, breath=None):
        self.breaths.append(breath)
        self.calls.append("composite")
        out.write_bytes(MP4 + f"comp:{person.name}".encode())
        return out

    def save_voice_conds(self, voice, out):
        self.calls.append("save_voice_conds")
        out.write_bytes(b"\x10\x00\x00\x00\x00\x00\x00\x00{\"__metadata__\":{}}   ")
        return out

    def load_voice_conds(self, path):
        self.calls.append("load_voice_conds")
        return {"conds": path.read_bytes()}

    def estimate_age(self, photo):
        return self.looks_age


AGES = {"chronological": "33", "as_is": "73", "fixed": "71", "declining": "as_is"}


def open_session(c, files=None):
    f = {"consent_clip": ("consent.wav", WAV + b"consent", "audio/wav")}
    f.update(files or {})
    r = c.post("/session/open", files=f, data=AGES, headers=AUTH)
    assert r.status_code == 200, r.text
    return r.json()


def wait_build(c, sid):
    for _ in range(400):
        s = c.get(f"/build/{sid}", headers=AUTH).json()
        if s["done"] or s["error"]:
            return s
        time.sleep(0.02)
    raise AssertionError("build never finished")


def full_build(c):
    o = open_session(c)
    r = c.post("/build", data={"session_id": o["session_id"]}, headers=AUTH, files={
        "photo": ("p.jpg", b"\xff\xd8\xff" + b"jpeg", "image/jpeg"),
        "voice_sample": ("v.wav", WAV + b"voice", "audio/wav")})
    assert r.status_code == 200, r.text
    return o, wait_build(c, o["session_id"])


def test_open_reports_buckets_versions_and_everything_missing(tmp_path):
    with make_lab(tmp_path, CacheModels()) as c:
        o = open_session(c)
        assert o["buckets"] == {"as_is": 72, "fixed": 70}          # 73 -> 72, 71 -> 70
        assert set(o["versions"]) == {"voice_conds", "face", "idle", "filler_take", "filler_clip"}
        assert "voice_conds" in o["missing"] and "as_is/72/face" in o["missing"] and "fixed/70/idle" in o["missing"]
        assert "as_is/72/take_filler_remember" in o["missing"]
        assert c.get("/health", headers=AUTH).json()["versions"] == o["versions"]


def test_missing_bucket_is_built_with_the_bucket_age_and_handed_back(tmp_path):
    models = CacheModels()
    with make_lab(tmp_path, models) as c:
        o, st = full_build(c)
        assert st["done"] and st["error"] is None, st
        assert "age:72.0" in models.calls and "age:70.0" in models.calls    # faces at the bucket age
        items = st["items"]
        assert {"voice_conds", "as_is/72/face", "as_is/72/idle", "fixed/70/take_filler_ah"} <= set(items)
        assert set(st["clips"]["as_is"]) >= {"idle", "filler_remember", "filler_nod"}


def test_cache_hit_builds_nothing_and_voice_follows_the_exact_age(tmp_path):
    models = CacheModels()
    with make_lab(tmp_path, models) as c:
        _, st = full_build(c)
        got = {k: c.get(u, headers=AUTH).content for k, u in st["items"].items()}
        # A new session from the phone's cache: everything uploaded, nothing missing.
        o = open_session(c, {"voice_conds": ("voice_conds.safetensors", got["voice_conds"], "application/octet-stream")})
        sid = o["session_id"]
        for tl, b in o["buckets"].items():
            files = [("face", ("face.png", got[f"{tl}/{b}/face"], "image/png")), ("idle", ("idle.mp4", got[f"{tl}/{b}/idle"], "video/mp4"))]
            files += [("takes", (f"take_{n}.wav", got[f"{tl}/{b}/take_{n}"], "audio/wav")) for n in ("filler_remember", "filler_sigh", "filler_ah")]
            r = c.post("/session/bucket", data={"session_id": sid, "timeline": tl, "bucket": str(b)}, files=files, headers=AUTH)
            assert r.status_code == 200, r.text
        assert r.json()["missing"] == []
        # PC-7: what the session holds is byte-identical to what the build handed out.
        root = tmp_path / "sessions" / sid
        assert (root / "as_is_face.png").read_bytes() == got["as_is/72/face"]
        assert (root / "fixed_idle.mp4").read_bytes() == got["fixed/70/idle"]
        assert (root / "as_is_take_filler_ah.wav").read_bytes() == got["as_is/72/take_filler_ah"]
        assert (root / "voice_conds.safetensors").read_bytes() == got["voice_conds"]
        before = len(models.calls)
        r = c.post("/build", data={"session_id": sid}, headers=AUTH)          # no recording needed
        assert r.status_code == 200 and r.json()["missing"] == []
        st2 = wait_build(c, sid)
        assert st2["done"] and st2["error"] is None, st2
        new = models.calls[before:]
        assert not any(x.startswith("age:") or x.startswith("tts:") or x == "voice" for x in new)   # nothing rebuilt
        assert all(t.n != 200 for t in models.tracks[-6:])                     # no idle loop rendered again
        # The fillers' voices were aged with the exact looks ages (73 and 71), not the buckets.
        assert any(x.startswith("age_voice:73.0:33.0") for x in new) and any(x.startswith("age_voice:71.0:33.0") for x in new)
        assert not any(x.startswith("age_voice:72.0") or x.startswith("age_voice:70.0") for x in new)


def test_build_without_the_recording_is_refused_when_it_is_needed(tmp_path):
    with make_lab(tmp_path, CacheModels()) as c:
        sid = open_session(c)["session_id"]
        assert c.post("/build", data={"session_id": sid}, headers=AUTH).status_code == 400


def test_under_18_face_is_refused_and_the_session_wiped(tmp_path):
    with make_lab(tmp_path, CacheModels(looks_age=15.0)) as c:
        sid = open_session(c)["session_id"]
        r = c.post("/build", data={"session_id": sid}, headers=AUTH, files={
            "photo": ("p.jpg", b"\xff\xd8\xff" + b"jpeg", "image/jpeg"), "voice_sample": ("v.wav", WAV + b"v", "audio/wav")})
        assert r.status_code == 422
        assert c.get(f"/build/{sid}", headers=AUTH).status_code == 404


def test_bad_uploads_are_refused(tmp_path):
    with make_lab(tmp_path, CacheModels()) as c:
        o = open_session(c)
        sid = o["session_id"]
        post = lambda files, b=72: c.post("/session/bucket", data={"session_id": sid, "timeline": "as_is", "bucket": str(b)}, files=files, headers=AUTH)
        assert post([("face", ("face.png", b"not a png", "image/png"))]).status_code == 400
        assert post([("idle", ("idle.mp4", b"\x80\x04pickle", "video/mp4"))]).status_code == 400
        assert post([("takes", ("take_../../x.wav", WAV, "audio/wav"))]).status_code == 400
        assert post([("takes", ("take_other.wav", WAV, "audio/wav"))]).status_code == 400
        assert post([("face", ("face.png", PNG, "image/png"))], b=80).status_code == 409    # not this call's bucket
        bad = c.post("/session/open", files={"consent_clip": ("c.wav", b"no", "audio/wav")}, data=AGES, headers=AUTH)
        assert bad.status_code == 400


def test_close_and_idle_wipe_everything(tmp_path):
    with make_lab(tmp_path, CacheModels()) as c:
        sid = open_session(c)["session_id"]
        assert (tmp_path / "sessions" / sid / "consent.wav").exists()
        assert c.post("/session/close", data={"session_id": sid}, headers=AUTH).json() == {"deleted": True}
        assert not (tmp_path / "sessions" / sid).exists()
    now = [1000.0]
    store = SessionStore(tmp_path / "s2", clock=lambda: now[0])
    s = store.create()
    now[0] += 14 * 60
    assert store.get(s.id) is not None            # a request keeps it alive
    now[0] += 14 * 60
    assert store.get(s.id) is not None
    now[0] += 15 * 60 + 1
    assert store.sweep() == 1 and store.get(s.id) is None


# ---------------------------------------------------------------- fillers rendered ahead (PC-9.1, task 14)

VOICED = ("filler_remember", "filler_sigh", "filler_ah")


def test_build_hands_back_filler_clips_keyed_by_what_they_use(tmp_path):
    with make_lab(tmp_path, CacheModels()) as c:
        _, st = full_build(c)
        items = st["items"]
        # Voiced clips: the exact looks age (73.0 and 71.0). The silent nod: the bucket only.
        assert "as_is/72/filler_remember@73.0" in items and "fixed/70/filler_ah@71.0" in items
        assert "as_is/72/filler_nod" in items and "fixed/70/filler_nod" in items
        assert not any(k.startswith("as_is/72/filler_nod@") for k in items)


def test_cached_filler_clips_are_used_as_is_and_not_rendered(tmp_path):
    models = CacheModels()
    with make_lab(tmp_path, models) as c:
        _, st = full_build(c)
        got = {k: c.get(u, headers=AUTH).content for k, u in st["items"].items()}
        o = open_session(c, {"voice_conds": ("voice_conds.safetensors", got["voice_conds"], "application/octet-stream")})
        sid = o["session_id"]
        ages = {"as_is": "73.0", "fixed": "71.0"}
        for tl, b in o["buckets"].items():
            files = [("face", ("face.png", got[f"{tl}/{b}/face"], "image/png")), ("idle", ("idle.mp4", got[f"{tl}/{b}/idle"], "video/mp4"))]
            files += [("takes", (f"take_{n}.wav", got[f"{tl}/{b}/take_{n}"], "audio/wav")) for n in VOICED]
            files += [("clips", (f"filler_clip_{n}.mp4", MP4 + got[f"{tl}/{b}/{n}@{ages[tl]}"], "video/mp4")) for n in VOICED]
            files += [("clips", ("filler_clip_filler_nod.mp4", MP4 + got[f"{tl}/{b}/filler_nod"], "video/mp4"))]
            r = c.post("/session/bucket", data={"session_id": sid, "timeline": tl, "bucket": str(b), "filler_age": ages[tl]}, files=files, headers=AUTH)
            assert r.status_code == 200, r.text
        before = len(models.calls)
        assert c.post("/build", data={"session_id": sid}, headers=AUTH).status_code == 200
        st2 = wait_build(c, sid)
        assert st2["done"] and st2["error"] is None, st2
        new = models.calls[before:]
        assert not any(x.startswith("age_voice") or x.startswith("tts:") or x.startswith("silent") for x in new)   # nothing rendered
        root = tmp_path / "sessions" / sid
        assert (root / "as_is_filler_remember.mp4").read_bytes() == MP4 + got["as_is/72/filler_remember@73.0"]       # byte-identical
        assert (root / "fixed_filler_nod.mp4").read_bytes() == MP4 + got["fixed/70/filler_nod"]


def test_a_voiced_clip_for_another_age_is_refused_but_the_nod_needs_no_age(tmp_path):
    with make_lab(tmp_path, CacheModels()) as c:
        _, st = full_build(c)
        clip = MP4 + c.get(st["items"]["as_is/72/filler_remember@73.0"], headers=AUTH).content
        nod = MP4 + c.get(st["items"]["as_is/72/filler_nod"], headers=AUTH).content
        sid = open_session(c)["session_id"]
        base = {"session_id": sid, "timeline": "as_is", "bucket": "72"}
        old = [("clips", ("filler_clip_filler_remember.mp4", clip, "video/mp4"))]
        assert c.post("/session/bucket", data={**base, "filler_age": "72.4"}, files=old, headers=AUTH).status_code == 409
        assert c.post("/session/bucket", data=base, files=old, headers=AUTH).status_code == 409            # no age at all
        ok = [("clips", ("filler_clip_filler_nod.mp4", nod, "video/mp4"))]
        assert c.post("/session/bucket", data=base, files=ok, headers=AUTH).status_code == 200
        bad = [("clips", ("filler_clip_filler_unknown.mp4", nod, "video/mp4"))]
        assert c.post("/session/bucket", data=base, files=bad, headers=AUTH).status_code == 400
