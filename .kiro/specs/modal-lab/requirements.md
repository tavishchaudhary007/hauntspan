# Modal lab and a second call button (spec modal-lab)

The Colab lab works and stays as it is (notebook, `lab-server/` code, the "Call your future self" button). This adds a second,
always-on copy of the same lab on Modal, reached through the Worker, and a second button to test it.

## MODAL-1 The Modal app (`lab_modal/`)
- 1.1 `lab_modal/app.py`, Modal app `hauntspan-lab`: serves `lab-server/server.py`'s `create_app` with the real models, so every route
  and every request and response shape is the Colab server's (`/health`, `/setup`, `/session/open`, `/session/bucket`, `/build`, `/speak`,
  `/speak/cancel`, `/prerender`, `/clips/...`, `/session/close`, `/status`, `/data`). The pipeline is not rewritten; `lab-server/` is copied in.
- 1.2 Image: the lab environment's exact versions (`requirements.lock` = `lab-server/requirements-lock.txt`: Python 3.11, torch 2.6.0+cu124,
  Chatterbox 0.1.2, MediaPipe 0.10.21 ...), faster-whisper 1.0.3, CUDA 12.4 devel base (SAM builds its ops with nvcc and ninja), apt
  ffmpeg, libgl1, libglib2.0-0, git; SAM, LivePortrait and MuseTalk at the notebook's pinned commits. The Colab lab uses no mmcv/mmdet/mmpose
  (MediaPipe face box), so one image and one class.
- 1.3 GET `/warm` (token checked): returns `{"ready": true}` once the container is up and the models are loaded.
- 1.4 L4 GPU, models loaded once per container in `@modal.enter()`, `scaledown_window=120` (user decision 4 Dec; was 600), `min_containers=0`, `max_containers=1`
  (not 2: a session lives in one container's memory and /tmp; a second container would answer 404 for it), concurrent inputs on the
  one container. Memory snapshots off (models load into GPU memory; not tested with GPU snapshots).
- 1.5 Weights in the Volume `hauntspan-weights`, filled once by `download_weights` (SAM, MediaPipe tasks, LivePortrait, MuseTalk, sd-vae,
  whisper-tiny, face parsing, Chatterbox and faster-whisper caches, InsightFace when installed). Never downloaded in a request.
- 1.6 Auth: `X-Lab-Token` against the Modal Secret `hauntspan-lab` (`LAB_TOKEN`), the Colab server's own check.
- 1.7 Privacy: user files only in `/tmp/hauntspan` inside the container; wiped on `/session/close`, after 15 min idle (the lab's SessionStore)
  and when the container exits. Never in the Volume.
- 1.8 `lab_modal/README.md`: the user's steps (install, token, secret, download weights, deploy, $30 budget, Worker secrets).

## MODAL-2 Worker route
- 2.1 `/lab-modal/*` forwards to `MODAL_LAB_URL` with `X-Lab-Token: MODAL_LAB_TOKEN`; same route list as `/lab` plus GET `/warm`.
  The app never sees the URL or the token. `/lab` (Colab) unchanged.
- 2.2 Per device (`X-Device-Id`): 10 calls a day (a call = POST `/session/open` or `/setup`) and one open session at a time
  (freed by `/session/close`, DELETE `/session/<id>` or `/data`, or 15 min without a request). In-isolate counters (best effort, no KV).
- 2.3 Long responses: bodies stream as on `/lab`; the first byte may take up to 300 s (a cold start).

## MODAL-3 The second button
- 3.1 Future Self reveal: "Call (Modal)" next to "Call your future self", same style and size. Same CallController, call UI, recovery and
  phone cache; only the base path is `/lab-modal`. Switching labs forgets the saved session id (a session belongs to one lab), so the
  next call opens one on the chosen lab from the phone's cache or the saved recording.
- 3.2 Opening the Future Self screen sends GET `/lab-modal/warm` in the background, at most once every 5 min per app process.
- 3.3 Failure: the same safeguards (two fillers at most, one retry, then the on-device call); the note says
  "Lab unavailable, using on-device call".
- 3.4 A small "Modal" tag in the call corner; TalkBack labels on both buttons and the tag; the button row keeps its size (no shift).

## MODAL-4 Rules
Never commit keys, tokens, the Modal URL or weights (`lab_modal/.env`, `*.pt`, `*.pth`, `*.safetensors` ignored; `/.kiro` is not).
No other screen changes.

## MODAL-5 Tests
Modal button goes to `/lab-modal` (with the device id) and Colab stays `/lab`; warm at most once every 5 min; Modal failure falls back
to on-device with the note; Worker: `/lab-modal` forwards with the Modal secrets, `/warm`, per-device limits, `/lab` unchanged.
Measured later on Modal (BUILD_LOG): cold start, warm time to first sentence, GPU seconds per call.
