# Future Self Realistic: tasks

| # | Task | Status |
|---|------|--------|
| 1 | Spec (requirements, design, tasks), steering update | done |
| 2 | Licence check of every model, `third_party/NOTICE.md` | done |
| 3 | Lab core: `cache.py` (sessions, keys, splitter), `server.py` with injected models | done |
| 4 | Model glue: `aging.py`, `voice.py`, `motion.py`, `lipsync.py`, `composite.py`, `models_real.py` | done (not run on a GPU yet) |
| 5 | `lab_server.ipynb` (pinned commits, weights, tunnel, keep-alive, wipe), `requirements.txt`, README | done |
| 6 | Python tests with fake models (18) | done |
| 7 | Worker `/lab/*` proxy and text `live_token`, tests | done |
| 8 | Android core: splitter, cache key, planner, fallback, retry, clip cache, tests (14) | done |
| 9 | Android: lab client, recorder, ExoPlayer adapter, Live text mode | done |
| 10 | Android: setup flow, realistic call screen, fallback wiring, delete face and voice | done |
| 11 | Paste worker.js into Cloudflare, add secrets LAB_URL and LAB_TOKEN | todo (user) |
| 12 | First Colab run: fix model glue if needed, fill the README timings | todo |
| 13 | Phone check: setup end to end, a call per timeline, barge-in, chips, candlelight, delete | todo |

Built notes:
- Aging default SAM (MIT code); FADING has no licence file and is opt-in only. LivePortrait's
  InsightFace models, SAM's StyleGAN ops and dlib's landmarks are non-commercial (NOTICE.md).
- MuseTalk's own download script switches to a mirror (hf-mirror.com); the notebook downloads from
  huggingface.co directly instead.
- `gemini-3.8-live` with TEXT output is not yet tested live; if Google refuses TEXT for that model,
  the call ends with the token message and the user gets the on-device call next time.
- Debug APK 204 MB (Media3 and CameraX video add about 4 MB).
