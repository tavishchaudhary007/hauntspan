"""Spec lab-call-speed task 8: /prerender says which clips are real lip-synced clips, so a day's greeting is never a degraded one."""
import time

from test_server import AUTH, lab, ready  # noqa: F401  (lab is a pytest fixture)


def run_job(c, sid, items):
    r = c.post("/prerender", json={"session_id": sid, "timeline": "as_is", "items": items}, headers=AUTH)
    assert r.status_code == 200
    job = r.json()["job"]
    for _ in range(300):
        st = c.get(f"/prerender/{job}", headers=AUTH).json()
        if st["done"]:
            return st
        time.sleep(0.02)
    raise AssertionError("prerender never finished")


def test_real_clips_are_reported_as_synced_one_flag_per_sentence(lab):
    c, models, _ = lab
    sid, _ = ready(c)
    st = run_job(c, sid, [{"key": "greet", "sentences": ["So... you finally called.", "Sit down."]}])
    assert len(st["items"]["greet"]) == 2 and st["synced"]["greet"] == [True, True]


def test_a_voice_over_fallback_is_not_reported_as_synced(lab):
    c, models, _ = lab
    sid, _ = ready(c)
    models.slow.set()                       # lip sync takes longer than the (0.3 s) sentence timeout: the voice-over fallback
    st = run_job(c, sid, [{"key": "greet", "sentences": ["Sit down."]}])
    assert len(st["items"]["greet"]) == 1 and st["synced"]["greet"] == [False]      # a clip exists, but it is not lip-synced


def test_a_sentence_that_raises_ends_the_job_and_is_not_synced(lab):
    c, models, _ = lab
    sid, _ = ready(c)
    real = models.tts

    def boom(text, voice, timeline, out):
        if "Broken" in text:
            raise RuntimeError("tts failed")
        return real(text, voice, timeline, out)

    models.tts = boom
    st = run_job(c, sid, [{"key": "greet", "sentences": ["Fine.", "Broken line."]}])
    assert st["synced"]["greet"] == [True, False] and len(st["items"]["greet"]) == 1
