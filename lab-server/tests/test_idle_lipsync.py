"""User decision 3 Dec (flag idle_lipsync): lip sync over the generated idle loop, no new word-timed motion per sentence."""
import json

from fastapi.testclient import TestClient

import flags
from cache import SessionStore
from server import create_app
from test_server import AUTH, TOKEN, FakeModels, ready


class Counting(FakeModels):
    def __init__(self):
        super().__init__()
        self.tracks_made, self.lip_bases = 0, []

    def animate_track(self, face, track, out):
        self.tracks_made += 1
        return self._w(out, f"track:{getattr(track, 'n', 0)}")

    def lipsync(self, base, start_s, audio, out):
        self.lip_bases.append(base.name)
        return super().lipsync(base, start_s, audio, out)


def make(tmp_path, models, on):
    flags.reset()
    flags.update({"idle_lipsync": on})
    return TestClient(create_app(models, SessionStore(tmp_path / "s"), TOKEN, sentence_timeout=30.0))


def speak(c, sid, text):
    r = c.post("/speak", json={"session_id": sid, "timeline": "as_is", "sentences": [text], "request_id": "il-" + str(abs(hash(text)) % 999)}, headers=AUTH)
    return [json.loads(x) for x in r.text.splitlines() if x.strip()]


def test_on_the_sentence_is_lip_synced_over_the_idle_loop_with_no_new_motion(tmp_path):
    models = Counting()
    c = make(tmp_path, models, True)
    sid, st = ready(c)
    assert st["done"] and st["error"] is None
    made_at_setup = models.tracks_made              # the idle loops and the two lip-sync loops
    lines = speak(c, sid, "Hello from the idle loop.")
    assert lines[0]["url"] and lines[0]["lipsync"] is True
    assert models.tracks_made == made_at_setup        # no LivePortrait motion for the sentence
    assert models.lip_bases[-1] == "as_is_lipbase.mp4"
    speak(c, sid, "And a second line.")
    assert models.tracks_made == made_at_setup        # the loop is made once per session


def test_off_keeps_the_word_timed_motion(tmp_path):
    models = Counting()
    c = make(tmp_path, models, False)
    sid, _ = ready(c)
    lines = speak(c, sid, "Word timed motion.")
    assert lines[0]["url"]
    assert "lipbase" not in models.lip_bases[-1]                                   # the old base, not the idle loop
    assert not list((tmp_path / "s").rglob("*_lipbase.mp4"))                       # no idle loop made for lip sync
