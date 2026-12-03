"""Spec lab-call-speed tasks 15-18: the options are off by default, the frame-queue route is used only when its flag is on, and a failure
in it falls back to the video path with the same contract."""
import json

from fastapi.testclient import TestClient

import flags
from cache import SessionStore
from server import create_app
from test_server import AUTH, TOKEN, FakeModels, ready


class Packed(FakeModels):
    def __init__(self, fail=False):
        super().__init__()
        self.packed, self.fail = 0, fail

    def animate_track(self, face, track, out):
        return self._w(out, "track")

    def lipsync_pack(self, base, start_s, audio, out, check=None):
        if self.fail:
            raise RuntimeError("queue broke")
        self.packed += 1
        return self._w(out, "packed")


def speak(c, sid, text, rid):
    r = c.post("/speak", json={"session_id": sid, "timeline": "as_is", "sentences": [text], "request_id": rid}, headers=AUTH)
    return [json.loads(x) for x in r.text.splitlines() if x.strip()]


def make(tmp_path, models, **fl):
    flags.reset()
    flags.update({"idle_lipsync": True, **fl})
    return TestClient(create_app(models, SessionStore(tmp_path / "s"), TOKEN, sentence_timeout=30.0))


def test_frame_queue_and_matte_cache_are_on_by_default():
    flags.reset()
    snap = flags.snapshot()
    assert snap["frame_queue"] is True        # measured 4 Dec: faster, less VRAM, one lossy step fewer
    assert snap["matte_cache"] is True        # measured 4 Dec: -2.0 s; the user saw no difference in the side-by-side pictures
    assert not any(snap[k] for k in ("vae_fast", "gpu_pack", "overlap_composite"))


def test_a_selfcheck_can_name_the_latest_finished_session(tmp_path):
    class Checked(Packed):
        def check_vae(self, face, track, workdir):
            return {"ok": True}

    c = make(tmp_path, Checked())
    assert c.post("/selfcheck", json={"session_id": "latest", "timeline": "as_is", "name": "vae"}, headers=AUTH).status_code == 409
    ready(c)
    r = c.post("/selfcheck", json={"session_id": "latest", "timeline": "as_is", "name": "vae"}, headers=AUTH)
    assert r.status_code == 200 and r.json() == {"ok": True}


def test_flag_off_uses_the_video_path(tmp_path):
    m = Packed()
    c = make(tmp_path, m, frame_queue=False)
    sid, _ = ready(c)
    lines = speak(c, sid, "Plain line.", "fq-1")
    assert lines[0]["url"] and lines[0]["lipsync"] is True
    assert m.packed == 0


def test_flag_on_sends_frames_straight_to_the_packer(tmp_path):
    m = Packed()
    c = make(tmp_path, m, frame_queue=True)
    sid, _ = ready(c)
    before = m.packed
    lines = speak(c, sid, "Queue line.", "fq-2")
    assert lines[0]["url"] and lines[0]["lipsync"] is True
    assert m.packed == before + 1


def test_a_failing_queue_falls_back_to_the_video_path(tmp_path):
    m = Packed(fail=True)
    c = make(tmp_path, m, frame_queue=True)
    sid, _ = ready(c)
    lines = speak(c, sid, "Fallback line.", "fq-3")
    assert lines[0]["url"] and lines[0]["lipsync"] is True and "error" not in lines[0]


def test_the_gpu_pack_blur_kernel_is_the_one_opencv_uses():
    """pack_frames_gpu blurs with this kernel and mirrored borders; checked here against cv2.GaussianBlur with numpy standing in for torch."""
    import cv2
    import numpy as np
    import composite

    k = composite._gauss_kernel()
    rng = np.random.default_rng(1)
    m = rng.random((40, 50)).astype(np.float32)
    r = k.size // 2
    p = np.pad(m, ((0, 0), (r, r)), mode="reflect")
    h = sum(k[j] * p[:, j:j + m.shape[1]] for j in range(k.size))
    p = np.pad(h, ((r, r), (0, 0)), mode="reflect")
    v = sum(k[j] * p[j:j + m.shape[0], :] for j in range(k.size))
    assert np.abs(v - cv2.GaussianBlur(m, (0, 0), composite.FEATHER_PX)).max() < 1e-4
