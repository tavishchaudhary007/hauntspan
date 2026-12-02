# Hauntspan lab server

The "lab" behind the realistic Call Your Future Self (spec `.kiro/specs/future-self-realistic`). It
runs on a free Google Colab T4 GPU: your real face aged (SAM, or FADING if you opt in), your own cloned
voice (Chatterbox, fallback OpenVoice v2), head motion from your own selfie video (LivePortrait), lip
sync (MuseTalk v1.5), composited into a haunted study. The phone talks to it only through the Worker,
which adds the lab token; the phone never sees the lab URL or token.

Licences: `third_party/NOTICE.md`. FADING has no licence file and is off by default.

## Run it on Colab

1. Make a long random lab token, for example `python -c "import secrets; print(secrets.token_urlsafe(32))"`.
2. Cloudflare dashboard > your Worker > Settings > Variables and secrets: add secret `LAB_TOKEN` with
   that value. (`LAB_URL` comes in step 6.)
3. Open `lab_server.ipynb` in Colab (File > Upload notebook, or open it from GitHub).
4. Runtime > Change runtime type > **T4 GPU**. Add the Colab secret `LAB_TOKEN` (key icon) with the
   same value. If `REPO_BRANCH` does not yet contain `lab-server/`, upload this folder to
   `/content/hauntspan/lab-server` instead.
5. Runtime > **Run all**. First run downloads about 8 GB of weights.
6. Cell 6 prints `LAB_URL = https://....trycloudflare.com`. Put it in the Worker secret `LAB_URL`.
   The quick-tunnel URL changes every time the notebook starts.
7. Leave cell 7 (keep-alive) running. When done, stop it and run cell 8 to wipe everything.

Colab's free tier disconnects after idle time and limits daily GPU use. When the lab is asleep the app
falls back to the on-device call by itself.

## Endpoints (all need `X-Lab-Token`)

| Method | Path | What |
|---|---|---|
| GET | `/health` | Model readiness and GPU name |
| POST | `/setup` | multipart `photo`, `driving_video`, `voice_sample`, `consent_clip`, form `chronological`, `as_is`, `fixed`, `younger`. Returns `session_id` and `status_url`; setup runs in the background. |
| GET | `/setup/{id}` | `stage`, `progress` 0..1, `done`, `error`, and when done the clip URLs (idle loop and 4 fillers per timeline) |
| POST | `/speak` | `{session_id, timeline, sentences[]}`. Streams NDJSON, one line per sentence (`index`, `text`, `url`, `lipsync`) as soon as each is ready, then `{"done": true}`. Over 90 s a sentence comes back as voice over the idle loop (`lipsync: false`). |
| POST | `/prerender` | `{session_id, timeline, items[{key, sentences}]}`, then poll `GET /prerender/{job}` |
| GET | `/clips/{id}/{name}` | One rendered MP4 (720 x 1280 H.264) |
| DELETE | `/session/{id}` | Wipes every file of the session |

Clips are cached by `sha256(session, timeline, text)`. Nothing is logged: uvicorn's access log is off
and the server never prints request data. Uploads live only in `/tmp/hauntspan/<session>/`, raw
uploads are deleted once rendered, and sessions are wiped after 2 hours, on DELETE and at shutdown.

## Tests (no GPU)

```
pip install -r requirements-test.txt
pytest -q
```
The tests inject fake models: endpoint auth, setup progress, streaming order, cache keys, the 90 s
timeout path, wipe on delete and expiry, plus property tests for the sentence splitter and cache keys.

## Realism pipeline (spec `.kiro/specs/real-call-realism`)

Per spoken line: Chatterbox (unshifted voice) -> `aged_voice.py` (Praat pitch, tremor, formants, tempo, pauses, breath,
-16 LUFS; settings in `call_meta.json` under `age_voice`) -> `life.py` motion track (blinks off the stress peaks, nods on
them, brows on a question) -> `Animator.animate_track` (LivePortrait from a generated template) -> MuseTalk from frame 0 ->
composite with breathing. Setup renders an 8 s looping `{future}_idle.mp4` the same way. Env flags `AGE_VOICE` and
`IDLE_LIFE` (default on; the notebook sets them). If the generated-motion path fails the lab logs
`[idle-life] fallback: ...` and uses the old footage-driven base clip; if aging fails it logs `[age-voice] fallback: ...`
and uses the old ffmpeg shift. GPU-only parts not yet run: `Animator.animate_track`, `Animator.open_ratio`; tune
`motion.BROW_Y` (size and sign) and the eye open ratio on the first run.

## Timings

Not yet measured: I have no T4 here. Fill this in from the first real run (the notebook prints the
load time; the phone's setup screen shows each stage).

| Step | Expected on a T4 | Measured |
|---|---|---|
| Load all models | 2-4 min | |
| `/setup` (3 timelines, aging + 10 s loop + 4 fillers each) | 6-12 min | |
| One sentence (`/speak`, about 5 s of speech) | 15-30 s | |
| Chip prerender (4 chips x 3 timelines) | 10-20 min, in the background | |

The phone gives a sentence 20 s before it answers that turn by candlelight (on-device) instead, so a
slow T4 shows up as more candlelight turns, not as a frozen call.

## First-run checks

The model glue follows each project's own inference code at the pinned commits (SAM's notebook,
LivePortrait's `inference.py`, MuseTalk's `scripts/realtime_inference.py`, Chatterbox's API) but has
not run on a GPU yet. On the first run, check: the aged face keeps your identity, LivePortrait's output
file is found, MuseTalk's mouth lines up, and the person sits in front of the armchair.
