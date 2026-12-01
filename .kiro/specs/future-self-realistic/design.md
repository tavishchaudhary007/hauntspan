# Future Self Realistic: design

## Pieces
```
phone (brain: Gemini Live TEXT + tools)  --text sentences-->  Worker /lab/*  --X-Lab-Token-->  Colab lab
phone (ExoPlayer playlist)               <--MP4 clips------   Worker /lab/*  <--------------  (cloudflared tunnel)
```

### Lab server (`lab-server/`)
- `server.py`: `create_app(models, store, token)`. Models are injected (`Models` protocol), so tests use
  fakes and the notebook passes `models_real.RealModels`. One GPU worker thread serialises model work.
- `cache.py`: `SessionStore` (one temp folder per session, 2 h TTL, wipe on delete and shutdown),
  `clip_key` (sha256 of session, timeline, normalised text, 32 hex), `split_sentences`.
- `aging.py`: dlib landmarks, FFHQ alignment quad, SAM (or FADING when opted in) on the aligned crop,
  feathered paste-back onto the real photo.
- `voice.py`: Chatterbox conditionals per session (OpenVoice v2 fallback), then the timeline pitch and
  pace shift with ffmpeg (`asetrate` + `atempo`).
- `motion.py`: LivePortrait in-process (FP16, pose-friendly, paste-back) driven by the first 5 s of the
  selfie video played forward and backward: a seamless 10 s idle loop with a quiet mouth.
- `lipsync.py`: MuseTalk v1.5 in-process, following `scripts/realtime_inference.py`: each idle loop is
  prepared once (boxes, latents, masks), each sentence starts at the session's loop cursor.
- `composite.py`: MediaPipe selfie segmenter mask, Gaussian feather, warm candle grade, placed at 80%
  width with its centre at 53% height (head and shoulders in the middle third, in front of the chair),
  piped to ffmpeg H.264 720 x 1280.

Setup renders per timeline: aged face, base loop, idle composite, 4 fillers (3 spoken, 1 silent nod).
`/speak` streams NDJSON lines in order; each sentence has 90 s, then voice over the idle loop.

### Worker
- `/lab/*` with an allow-list of routes and methods, app token checked first, `X-Lab-Token` added,
  only safe request and response headers copied, bodies streamed both ways, errors logged by type only.
- `live_token` with `modality: "TEXT"` mints a text-output token.

### Android (`futureself/lab/`, `ui/futureself/Lab*`)
- `LabCore.kt` (pure, unit-tested): `LabSentences` (same rules as the server), `ClipKey` (same key),
  `PlaybackPlanner`, `FallbackPolicy`, `retrying`, `LabClipCache`, `LabConstants`.
- `LabClient.kt`: OkHttp to the Worker's `/lab` routes; multipart upload with byte progress; NDJSON
  reader; `LabStore` (session id in DataStore, clips and recordings in no-backup storage).
- `LabMedia.kt`: `WavRecorder` (24 kHz WAV, level meter) and `LabPlayer` (ExoPlayer mirroring the
  planner: current clip plus queued answers, so clips run gaplessly; idle repeats).
- `LabController.kt`: setup steps, upload with 3 tries, status polling, clip download, chip prerender,
  and the call: Live TEXT session, mic edges (barge-in; filler 600 ms after the user stops), reply split
  into sentences, `/lab/speak`, clips queued as they arrive, a 20 s watch for candlelight.
- `LabScreens.kt`: setup flow (consent line, voice script, 10 s video with prompts, photo, brewing
  progress) and the call (PlayerView, candle flicker and vignette, captions, self-view, timer, chips,
  timeline switch, the shared call bar, the likeness notice).
- `FutureSelfViewModel.callBest`: lab call when set up and healthy, else the on-device call (with the
  candlelight line when the lab was set up but is asleep).

## Playlist
```
listening:   [idle loop, repeat]
user stops:  [filler] -> queue answers in sentence order as they arrive (gapless)
done:        last answer ends -> [idle loop, repeat]
barge-in:    cancel -> [idle loop]; late clips of that turn are ignored
chip:        cached clips play at once (no filler)
20 s, no clip: candlelight turn: on-device face + phone voice, then back to idle
```

## Chips
Chip answers are the engine-built `OfflineLines` (numbers from the engine only), split into sentences,
prerendered per timeline, and cached under `ClipKey(session, timeline, sentence)`. When the engine's
numbers change, the key changes, so a stale clip is never played; the chip then goes to the live brain.
