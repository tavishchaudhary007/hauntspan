# Design: diagnosis and plan (4 Dec, waiting for approval)

Labels: MEASURED (phone log 4 Dec 01:21-01:34, Modal), CODE (read from the code), POSSIBLE (not confirmed), ESTIMATE.

## P1 Gemini's 27 s setup
- MEASURED: token 0.4-0.5 s; `setupComplete` 26.7 s and 27.1 s after `connect()` on both calls; model gemini-3.8-live (the lab
  call starts on 3.8).
- CODE: the 27 s is timed from `connector.connect()`, so it holds the WebSocket handshake and Gemini's setup together; `onOpen` is
  not logged. There is no fixed delay, retry or wait in our code before `setupComplete` (the 30 s fallback timer applies only to
  gemini-4-live). The setup message carries the system prompt (`LivePrompts.system`, with memory), every tool declaration, input and
  output transcription, session resumption and context compression. The call screen opens the socket only after the lab is ready.
- POSSIBLE causes, in order: (a) the setup payload (prompt plus tools) is slow for the model to accept; (b) the 3.8 model's own setup
  time; (c) the handshake (DNS/TLS) through the phone's network. Not confirmed.
- Plan P1-a (log only): time `connect`, `onOpen`, setup sent (with its size in bytes), `setupComplete`, first mic chunk sent, first
  text, first complete sentence. P1-b: a debug-only test call with no tools and a short prompt to split (a) from (b). P1-c (after
  approval): open Gemini during the last part of the lab restore (when the build reports its last stage), only after the user tapped
  Call, and close it if the call is not reached within 60 s. Never before a tap, never kept between calls.
- Benefit: up to -27 s per call (ESTIMATE). Effort: small (logs), medium (early open). Quality: none. GPU cost: none.

## P2 Unsolicited Gemini turns
- MEASURED: turns 3-13 all logged "no mic speech yet"; mic peaks 0.000-0.024 (threshold 0.012); each new turn cut in.
- CODE: when nothing plays, the mic audio goes to Gemini as it is (`EchoGuard.pass`), and Gemini's own voice activity detection
  decides turns. Our "no mic speech" flag comes only from our local level meter, so it can be wrong: Gemini can hear speech our meter
  calls silence. User transcriptions (`inputTranscription`) are shown as captions but not logged.
- POSSIBLE: (a) your speech, quiet on the call mic with noise suppression, heard by Gemini but under our meter; (b) noise; (c) the
  speaker's echo after the 400 ms tail; (d) Gemini continuing by itself. Not confirmed.
- Plan P2-a (log only): log for each Gemini turn whether an input transcription came before it (its length, not the words) and the
  mic RMS in the 2 s before it. P2-b (after P2-a): if turns come with no input transcription, do not send them to the lab (no GPU);
  measure the wasted GPU from the lab's `[speak]` cancel lines.
- Benefit: no wasted renders. Effort: small. Quality: none.

## P3 A cancel counted as a network failure (CONFIRMED bug)
- MEASURED: 01:31:13 turn 8 cut in on t5-dee2; the reset stream was classified NETWORK -> RETRY, the retry was cancelled again
  (IOException Canceled) -> FALLBACK_TO_DEVICE. The lab call was lost.
- CODE: `answer()` treats "got == 0 and myTurn == turn" as a failure; a cut-in cancels before the newer turn bumps `turn`.
- Fix: the request carries why it was cancelled (cut-in, barge-in, hang-up, switch); a cancelled request ends quietly, no retry,
  no counter, no fallback, and its clips are never played. Tests for each kind. Effort small. Cost: saves the duplicate render.

## P4 Restore after a Modal scale-down
- MEASURED: wake about 180 s; open 8.8 s; upload 21.5 s (as_is 1688 KB in 19.3 s, fixed 1127 KB in 2.2 s); lab build 111 s;
  ready 146 s after the wake.
- CODE: the phone keeps face, idle loop, filler takes, voice_conds and filler clips. Only in the lab: lip-sync bases, avatar
  features (detection, parsing, VAE latents), matte cache, think clips, warm-up.

| Asset | Where now | Size (ESTIMATE) | Rebuild (MEASURED T4) | Restore | GPU/model dependent | Privacy | Worth it |
|---|---|---|---|---|---|---|---|
| Lip-sync base x2 | lab /tmp | 1-3 MB each mp4 | 34-42 s each | about 1 s upload | model version | face video, like the idle loop | yes |
| Think clips x6 | lab /tmp | about 0.3 MB each | seconds | upload | no | face video | small win |
| Avatar features | lab GPU memory | tens of MB (latents fp16) | 31 s + 20 s | upload + load | model version and dtype | face-derived features | maybe; needs your privacy approval |
| Matte cache | lab memory | 15 MB a loop | made during the first line | | | face mask | no |
| voice_conds | phone (already) | 161 KB | | | | voice-derived | already done |

- The 19.3 s for 1.7 MB is about 90 KB/s: far below the phone's network. POSSIBLE: the upload went while the container was still
  busy or through one slow Worker request; to time per item.
- Privacy design for derived features on the phone: app-private storage, encrypted with an Android Keystore key, inside the 400 MB
  cap, keyed by recording hash, exact looksAge and model versions, deleted with "Delete my data". Not stored in any cloud.
- Plan: (1) cache both lip-sync bases and think clips on the phone like the idle loop (versioned, exact age); (2) time the uploads;
  (3) avatar features only after your approval. Benefit ESTIMATE: build 111 s -> about 25 s.

## P5 No cached greeting
- CODE: the greeting is rendered only by the background `LabCacheWorker` (after the daily sync), keyed to the day, the exact
  looksAge and the text. MEASURED: no `background build` or `greeting:` line in today's log, so it did not run today; and your
  looksAge changed (3 fillers were re-rendered for a new age), which also invalidates the old greeting.
- Plan: log why the worker skipped; render the greeting in the restore build itself when it is missing (one sentence, before the
  call can start only if it fits in the build time, else after). Never re-render a valid one.

## P6 Modal snapshots
- See spec modal-lab-snapshots. Nothing measured yet: needs `modal app logs` with new timing lines.

## P7 Second future later (approved)
- Lab: the build reports the first future callable (`done` true, `ready_timelines: [first]`), then finishes the second future's
  fillers, think clips, lip-sync base and avatar on the same background path as the avatar today (one GPU stage at a time, gives way
  to any /speak between stages, cancelled with the session). Phone: switching early shows "Your other future is still arriving..."
  and switches when it is ready. ESTIMATE: first future callable about 60-70 s sooner on the T4.

## P8 Voice clarity
- Plan: one `/selfcheck name=voice` on a fixed sentence that writes A (the reference sample), B (raw Chatterbox), C (after ageing)
  and D (audio from the final packed mp4) as wav files, plus loudness, peak, clipping count, speaking rate and noise floor; fp16 and
  fp32 B side by side. You listen and choose; nothing changes until you approve. Recording checks on the phone (noise, level,
  clipping, too little speech) and a "listen back" button: layout shown to you first.

## P9 Benchmarks
- The 0.87 s second-call reply: CODE: the lab caches each rendered sentence per session, timeline and text (`render_sentence`
  returns the existing `say_<key>.mp4`), and the phone caches it by the same key (download 1 ms). Gemini said the same 69-character
  greeting both times, so both caches hit.
- Tasks 19 and 21 need a call where you speak, `modal app logs hauntspan-lab`, and the Modal usage page.

## Round 5 design (4 Dec, plan only)

**Code facts (read, not measured)**
- The lab has ONE GPU worker, first come first served (`GuardedPool`, `server.py`). A running stage cannot be stopped; a live reply
  waits for the stage in progress. Background renders (`background_render`) already wait while `call_busy` and stop at their next
  stage when a `/speak` arrives, but a stage already on the GPU runs to its end.
- The warm-up line ("Hm.") is OFF (`LAB_WARMUP` is unset in `lab_modal/app.py`; default 0). So nothing warms the GPU kernels.
  The earlier guess that a practice line delays the first reply was wrong for this deploy.
- The phone starts `prerenderChips` (4 chips x each future, via `/prerender`) as soon as a preparation shows READY while the candle
  screen is open (`LabController.kt`, `PreparePhase.READY`). Those renders can still be running when the call starts.
- A tapped chip with no cached answer is sent to Gemini as a spoken question; its rendered answer is not stored as a chip.
- The container that served the call was the same one all morning (started 11:21:51, still running): no crash or restart.
  Session idle wipe is 15 min, so expiry does not explain "session none yet" either. Cause still unknown.

**Changes (after approval)**
1. Greeting in preparation: after the first future's lip-sync base and avatar are ready, `/prerender` the greeting for the selected
   future only, download, validate, store (existing `LabCache.greeting`), then announce ready. Timeout then ready anyway.
   Tell Gemini the greeting text was delivered (model turn in the setup history).
2. Chips: delete the post-ready and post-call chip prerender. On a tapped uncached chip, ask Gemini as now and store the rendered
   clips under the chip key. Cached chips still play at once.
3. Priority: optional renders (greeting after the call is gone, chip none) leave only the second future's work; it checks
   `call_busy` between stages and is not started while a reply is queued. Add queue-wait versus inference timing per stage.
4. First-reply cause: one instrumented call with timestamps per stage in the lab log (queue wait, tts, age voice, motion, lip sync,
   composite), run with chips disabled, then with LAB_WARMUP=1 for comparison. Decide from numbers.
5. Lost session: log the session id the phone holds, each status result and its error (timeout, 404, 5xx) and the lab's
   `/health` memory (RAM, VRAM) at each failure; recover by asking the lab for the existing session before any build.
