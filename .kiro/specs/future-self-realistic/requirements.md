# Future Self Realistic: requirements

v1, 30 Nov 2026. Upgrades Call Your Future Self from drawn makeup to realism: the real face aged by
a diffusion or style-based model, the user's own cloned voice, a moving head and shoulders, set in a
haunted study. Heavy AI runs on a free Google Colab T4 (the "lab"). The on-device future-self-call
(spec future-self-call) stays as the automatic fallback.

Changes only: the future-self feature, the Worker and the new `lab-server/` folder. Unchanged: Home,
Breakdown, Trends, About, the portrait, the monster, the watch app. No keys, tokens or model weights
in the repo. The call screen shows "AI-generated likeness of you. Not a prediction." Contract:
`.kiro/steering/future-self-call.md`.

## FR-A Lab server (`lab-server/`, Python)
- FR-A.1 `lab_server.ipynb`: one "Run all" Colab notebook. Installs dependencies, downloads weights
  (never committed), starts FastAPI and a cloudflared quick tunnel, prints the public URL. Models stay
  loaded on the GPU in FP16. A keep-alive cell.
- FR-A.2 `server.py` with `aging.py`, `voice.py`, `motion.py`, `lipsync.py`, `composite.py`,
  `cache.py`. Versions pinned in `requirements.txt`.
- FR-A.3 Models, each repo and licence checked and recorded in `third_party/NOTICE.md`:
  aging SAM by default (MIT code), FADING opt-in (no licence file, so the user must turn it on);
  voice Chatterbox (MIT), fallback OpenVoice v2 (MIT); head motion LivePortrait from the user's 10 s
  selfie video; lip sync MuseTalk on the base loop; compositing with MediaPipe selfie segmentation,
  feathered edges and a warm candle grade onto `assets/future_self_room.png`, the head and shoulders in
  the middle third in front of the armchair. 720 x 1280 H.264 MP4. Identity is kept; never a
  different face.
- FR-A.4 Aged voice: slightly lower pitch and slower pace per timeline; younger: slightly higher and
  quicker.
- FR-A.5 Endpoints, all requiring `X-Lab-Token`:
  `GET /health` (readiness, GPU name);
  `POST /setup` (multipart: photo, driving_video, voice_sample, consent_clip, ages for as_is, fixed,
  younger) ages the face per timeline, builds the voice embedding, renders a 10 s idle loop and 4
  filler clips per timeline, returns session_id and clip URLs, with progress the phone can poll;
  `POST /speak` (session_id, timeline, sentences[]) streams one MP4 per sentence as soon as it is
  ready; `POST /prerender` caches chip answers; `DELETE /session/{id}` wipes every file.
- FR-A.6 Clips cached by hash(session, timeline, text).
- FR-A.7 Privacy: nothing logged; uploads only in session temp folders; auto-wipe after 2 hours and at
  notebook shutdown.
- FR-A.8 90 s per sentence, then voice-only audio over the idle loop.
- FR-A.9 `lab-server/README.md` with Colab steps and measured timings.

## FR-B Worker
- FR-B.1 `/lab/*` proxies to secret `LAB_URL`, adding `X-Lab-Token` from secret `LAB_TOKEN`. The app's
  `X-App-Token` is checked first. Large uploads stream through. Nothing logged. The app never sees the
  lab URL or token.
- FR-B.2 `live_token` can mint a text-output token for the realistic call's brain.

## FR-C Android
- FR-C.1 One-time setup in the future-self feature: consent, a voice sample read from an on-screen
  script that starts "I'm [name], and I agree to Hauntspan cloning my voice for my own future-self
  calls.", a 10 s selfie video with prompts (nod, look left and right, smile, talk), then a photo, with
  the existing checks and retakes. Upload to `/lab/setup` with "Brewing future you..." progress.
- FR-C.2 Brain: Gemini Live, text responses, mic audio in, input transcription, the ghost-doctor-tools
  functions. Same persona rules (first person, two sentences, every number from a tool). Replies split
  into sentences and sent to `/lab/speak`.
- FR-C.3 Playback: Media3 ExoPlayer playlist. Idle loop while listening; a filler clip the moment the
  user stops speaking; then each sentence clip as it arrives, gaplessly; then idle again.
- FR-C.4 After setup, the four chips are prerendered on all three timelines and cached on the phone, so
  chips play instantly.
- FR-C.5 Overlay: candle flicker and vignette, captions, self-view, timer, Mute, Switch timeline, End,
  and the likeness notice.
- FR-C.6 Fallback: lab health fails, setup not done, or a sentence over 20 s: the on-device face and
  voice answer that turn, with "The lab is asleep, so future you came by candlelight instead."
- FR-C.7 "Delete my face and voice" deletes the lab session and the local cache.

## FR-D Tests
- FR-D.1 Python, with fake models: endpoint auth, cache keys, sentence splitting, the timeout path,
  wipe on delete.
- FR-D.2 Android: playlist order, filler-then-answer timing, fallback switching, cache hits, setup
  upload retry.
- FR-D.3 Properties: the sentence splitter never loses or reorders text; the cache key is stable.
