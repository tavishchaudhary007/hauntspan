"""Spec lab-call-speed task 11: silent thinking clips per future (flag `think_clips`), listed with the other clips of a build."""
import flags
from cache import SessionStore
from server import FILLERS, create_app
from test_server import AUTH, TOKEN, FakeModels, ready


class LongIdle(FakeModels):
    def __init__(self, idle_seconds=10.0, fail_think=False):
        super().__init__()
        self.idle_seconds = idle_seconds
        self.fail_think = fail_think
        self.cuts = []

    def duration(self, media):
        return self.idle_seconds

    def silent_segment(self, idle, start_s, seconds, out):
        if seconds != 2.0 and self.fail_think:
            raise RuntimeError("cut failed")
        self.cuts.append((start_s, seconds))
        return super().silent_segment(idle, start_s, seconds, out)


def make(tmp_path, models):
    flags.reset()
    return create_app(models, SessionStore(tmp_path / "sessions"), TOKEN, sentence_timeout=30.0)


def build(tmp_path, models):
    app = make(tmp_path, models)
    from fastapi.testclient import TestClient
    c = TestClient(app)
    return c, ready(c)


def test_each_future_gets_three_think_clips_cut_inside_the_idle_clip(tmp_path):
    models = LongIdle()
    c, (sid, status) = build(tmp_path, models)
    assert status["done"] and status["error"] is None
    for tl in ("as_is", "fixed"):
        assert {"think_0", "think_1", "think_2"} <= set(status["clips"][tl])
        assert {n for n, _, _ in FILLERS} <= set(status["clips"][tl])          # the fillers are unchanged
    cuts = [x for x in models.cuts if x[1] == 2.5]
    assert len(cuts) == 6 and all(0.0 <= s <= 10.0 - 2.5 for s, _ in cuts)


def test_off_means_no_think_clips_and_a_short_idle_clip_skips_them(tmp_path):
    models = LongIdle()
    app = make(tmp_path, models)
    flags.update({"think_clips": False})
    from fastapi.testclient import TestClient
    c = TestClient(app)
    sid, status = ready(c)
    assert not any(n.startswith("think_") for n in status["clips"]["as_is"])
    c2, (sid2, st2) = build(tmp_path / "b", LongIdle(idle_seconds=2.0))
    assert st2["done"] and not any(n.startswith("think_") for n in st2["clips"]["as_is"])


def test_a_failed_cut_never_fails_the_build(tmp_path):
    c, (sid, status) = build(tmp_path, LongIdle(fail_think=True))
    assert status["done"] and status["error"] is None
    assert not any(n.startswith("think_") for n in status["clips"]["as_is"])
    assert {n for n, _, _ in FILLERS} <= set(status["clips"]["as_is"])
