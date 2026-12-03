# Faster lab call replies on the Colab T4 (spec lab-call-speed)

Replaces the earlier lab-call-speed prompt. Builds on lab-call-no-answer (the /speak pile-up fix, done) and lab-call-phone-cache.

Target GPU: Colab T4 (Turing, 16 GB, no bf16). The same code must run on a Modal L4 (24 GB): nothing hard-codes T4 numbers (batch
sizes are probed, every flag has a safe fallback). There is no Modal code in this repo, so L4 behaviour is by design, not tested.

A little quality loss is allowed. Kept as they are: word-timed motion per line, face detection and parsing on every frame, the
aged voice at the exact looksAge, the 1440x1280 packed-alpha output, the /speak contract, the fallbacks, the call UI, captions,
other screens, Ghost Doctor, and the under-18 and consent rules.

## What the code already does (checked in `lab-server/`, 3 Dec)

- MuseTalk (UNet, VAE, position encoder, Whisper) and LivePortrait already run in float16 (`lipsync.py` `.half()`, `motion.py`
  `flag_use_half_precision=True`). Only Chatterbox (voice.py) is float32.
- All models are already loaded at server start (`RealModels.load()`); nothing warms them up.
- MuseTalk's avatar prep (face boxes, VAE latents, parsing masks) is cached per video path, so every answer line pays it in full:
  each line has its own word-timed LivePortrait video. Landmarks, face parsing and the VAE encode run one frame at a time.
- The next sentence starts rendering only after the current one is finished (the look-ahead overlaps the phone playing, not the GPU).
- Composite and encode: MuseTalk writes mp4v, ffmpeg re-encodes it with libx264, the compositor decodes it, segments each frame
  on the CPU and encodes again with libx264.

## SP-1 Baseline (first, before any change)

- One uncontended call (one question, nothing else running). Seconds per stage: Chatterbox TTS, aged voice, LivePortrait (source
  prep, animate, paste back), MuseTalk split into detect, parse, VAE encode, UNet, VAE decode and blend, then composite and encode.
  Also: time to first audio (TTS and aged voice done), time to the first lip-synced frame, clip ready time, and the per-line average.
- Substage timing is built into the lab (a per-request timer, one summary line), so every later task is measured the same way.
- A benchmark cell in the notebook renders the same line with chosen flags and prints the stage table, so each task's before and
  after seconds come from one Colab session by flipping its flag. It also saves the outputs for side-by-side checks.
- Logged in docs/BUILD_LOG.md before anything else changes.

## SP-2 float16 (flag `lab.fp16`, default on)

- Chatterbox runs under `torch.autocast(float16)`. Never bf16. The already-half MuseTalk and LivePortrait stay as they are; the
  flag also covers the models this spec moves to half (face parsing, landmarks, any new GPU step). Off = exactly today's models.
- Any layer that gives NaNs or audio clicks stays in float32 (the vocoder is the likely one); the BUILD_LOG names which.
- One line captured side by side, fp16 against fp32 (video files in the notebook for you to check).

## SP-3 Do once, not per line

- Keep the cached voice_conds (already done).
- LivePortrait: the aged face's source features (crop, appearance features, source keypoints) are computed once per session per
  bucket and reused by every line. Same output as computing them each time (checked pixel for pixel on one line).
- MuseTalk: **the reference-face latent reuse asked for cannot work with word-timed motion**: each line's frames differ, so their
  crops and latents differ. Not done; replaced by batching the VAE encode (SP-4). The idle loop keeps its per-video cache.
- Models stay loaded from server start. One dummy line is rendered once per server process (when the first session is ready) so the
  first real line does not pay CUDA setup, cuDNN tuning or first-use compile.

## SP-4 Batch on the GPU

- Face detection and face parsing on every frame, batched on the GPU. The VAE encode of the per-frame crops batched.
- LivePortrait and MuseTalk batch sizes: the largest that fits with float16, probed at the warm-up (try descending sizes, catch
  out-of-memory) and logged with the GPU name. Not a fixed number.
- If the batched detector gives different face boxes from MediaPipe, the difference is measured and shown (a little loss is OK).
- `torch.compile`: tried only if it helps on the T4 and compiles at startup (warm-up), never in a call. Otherwise skipped, and the
  result is written in the BUILD_LOG.

## SP-5 Encode on the GPU

- The composite encodes with `h264_nvenc` at the same size and packing; bitrate raised if the transparent edges show fringing.
- NVENC is probed once at startup (one tiny test encode). On any failure, or when the runtime has no NVENC library (common on
  Colab, which usually exposes compute only), the current libx264 encode is used, with one log line saying why.
- Fewer encode passes where it is free: MuseTalk frames go to the compositor without the mp4v and re-encode round trip.

## SP-6 Overlap stages

- While sentence N is in MuseTalk and composite, sentence N+1 runs its Chatterbox TTS and aged voice. Two lip-syncs never run at once
  (one MuseTalk lane). VRAM is watched (peak allocated logged per request) and the overlap switches itself off for the session if
  free VRAM falls under a floor. Flag `lab.overlap`, default on.

## SP-7 Shorter replies

- The Future Self call prompt only: 1 to 2 short sentences per reply, same persona and rules. Ghost Doctor prompts unchanged.

## SP-8 Done before the call (phone cache and the background build)

- **Greeting.** After the daily sync (same exact-looksAge gate as the fillers) the background job gets one fixed opening line from
  Gemini (call persona, today's summary), renders it at the exact looksAge per future, and stores it. When the call connects it
  plays at once. Gemini Live is told the line was already said, so it does not greet again. Without a cached greeting the call
  works as today (Gemini's greeting rendered live).
- **Chip answers.** The background job fixes today's chips, gets each answer from Gemini (call persona, today's summary; a new Worker
  route), and renders them at the exact looksAge. A chip tap plays the cached clip at once. Cache key: recording hash, future, exact
  looksAge, chip text hash, model versions. Inside the 400 MB cap; only today's set is kept; "Delete my data" wipes it.
- **Silent thinking clips.** A few per future per bucket (look down, slight sigh) from the idle pipeline, cached with the bucket.
  They play while a free answer renders, after the existing fillers. The filler limit (2) is unchanged.
- Reuse only when looksAge, text and versions match; otherwise rendered live as today.

## SP-9 Optional: TensorRT float16 engines (flag `lab.trt`, default off)

- Only if time remains before the deadline. LivePortrait and MuseTalk engines built at startup on the T4; side-by-side capture.

## Out of scope

Video chunk streaming (it changes /speak).

## Tests (targeted only)

- `lab.fp16` off gives today's output; session features reused across lines and rebuilt for a new bucket; cached greeting and chip
  answers reused only when looksAge, chip text and versions match; Delete wipes them; the NVENC fallback (lab pytest).
- Everything that needs the GPU is verified by you in Colab with the benchmark cell. The PC tests use fakes.


## Decisions of 3 Dec (from the user, after the plan)

- `lab.fp16` means Chatterbox under autocast only; off gives today's output exactly. MuseTalk and LivePortrait stay as they are (already half).
- MuseTalk per-bucket latents: dropped. Batch the VAE encode and the parsing instead. Anything that really is per bucket (the source
  face crop and the bbox) is cached.
- Face detection: if it is over 25 % of the line time in the baseline, a CPU thread pool first, a batched GPU detector only if that is
  not enough. The box difference on one line is shown.
- Overlap: only for the steps that really overlap; skipped if the measured gain is under 10 %.
- NVENC: probe once at startup with a log line; fall back to libx264.
- Modal: kept GPU-agnostic; the Modal lab is its own spec (lab_modal) and is not built here.
- Greeting: one fixed greeting per future per day, pre-rendered, Gemini told it already greeted; a miss uses today's live greeting.
- Chip answers: the Worker `/script` route with limits: at most 3 chips per future, rate limited per device, built only when the lab is
  reachable, otherwise skipped silently and the on-device lines used. The user pastes the new worker.js.
- Targets: proposed after the baseline. TensorRT: left out.
- Order of work: baseline, warm-up, LivePortrait source reuse, detection and parsing, bigger batches, Chatterbox fp16, shorter
  replies, greeting cache, NVENC, overlap, chip answers and thinking clips.

## Round 2 (3 Dec evening): replies in 12-17 s without a visible quality loss (PLAN, not approved)

Target, not a promise: 12-17 s from the question to the first clip on screen for a free-form reply. Evidence for this round is the 3 Dec read of the code
and the two benchmark runs (73-frame line, T4). Nothing here is measured on the new build.

- **SP-10 Prepare MuseTalk avatars before the call.** `LipSyncer._avatar` prepares all idle-loop frames lazily on the first lip sync (about 38 s per
  future on a T4, scaled from 13.9 s for 73 frames). It is moved to setup and background work.
  - SP-10.1 Both futures: a face box, landmarks, parsing mask and VAE reference latents for every idle-loop frame. Detection and parsing still run on
    every frame; only the time they run changes. The same MuseTalk code and settings, so the output is the same as the lazy path.
  - SP-10.2 The first future is prepared in setup; the second after setup is done, in the background. Background prep stops between 25-frame chunks when a
    call line arrives, and starts again after the call is quiet. One attempt and one retry per future, then it is left to the first line (the lazy path). No retry loop.
  - SP-10.3 Key: the sha256 of the idle-loop video, MuseTalk commit, the mask settings (cheek 50, top 0.62), crop margin and batch-independent code version.
    Any change means a rebuild. Exact looksAge and the 2-year buckets are untouched: the idle loop is still made at the exact age's strength.
  - SP-10.4 Lives in memory and the session's `/tmp` folder only. Cleared on `/session/close`, 15 min idle expiry, a recording change and a data-deletion request. Never in the Modal Volume.
    After a Colab or Modal restart the next setup prepares again (a cache miss costs the old lazy prep, never an error).
  - SP-10.5 Fix the "prerender gave up after 30 tries" fault by its cause. In `background_render`, a try was used up every 0.5 s while another render held
    `render_lock` (the 140 s warm-up line, or a call line), so 30 tries lasted 15 s and the message blamed the call. Only a real "gave way to a call line" counts as a try;
    waiting for the lock waits against one overall deadline (10 min), with the real reason in the log. The retry count stays at 30 for real give-ways.
- **SP-11 VAE decode.** First measure, in a benchmark cell, the split of `mt.vae_decode` into decode and GPU-to-CPU copy, and compare channels_last, cuDNN benchmark,
  `torch.inference_mode`, fp16 as is, batch 8, 12, 16 and 24, pinned memory. Adopt only what wins and keeps the same pixels (max difference stated).
  cuDNN autotune and warm-up happen at setup, not in a call. No batch above the current peak-VRAM budget (14.7 GB peak today).
- **SP-12 Matte cache and GPU pack.** The matte of each idle-loop frame is computed once (per future), after SP-10. Whether the original matte is good after lip sync is
  checked first, side by side, at the mouth, jaw, hair and silhouette; if not, the matte is cached only outside the mouth/jaw box and recomputed inside it. Resize, blur
  and pack move to the GPU only if the benchmark shows a net gain. CPU path stays as the fallback. Which encoder runs is logged; NVENC is not fixed in this round.
- **SP-13 No intermediate video.** MuseTalk hands frames to the compositor through a bounded queue instead of writing a silent `mp4v` file, muxing and decoding it again.
  Flag with the old path as the fallback. Frame order, the 1440 x 1280 packed alpha, audio sync, captions and cancellation are unchanged.
- **SP-14 Overlap.** While MuseTalk makes batch N+1, a second thread composites and encodes the finished frames. Bounded queue (at most 2 batches). Never two lip syncs at once.
  The `/speak` NDJSON contract and the pile-up fix are unchanged; the phone still gets one complete MP4 per sentence. Dropped if the median gain is under 10 %.
  Shares its gain with SP-12 (the composite time is counted once).
- **SP-15 Start the first sentence earlier.** Today `LabController.onTurnComplete` waits for Gemini's whole turn, then sends all sentences in one `/speak`. First only measure
  the gap between the first complete sentence and `turnComplete` (log lines, no behaviour change). Build it only if the median gap is over 1 s. Needs a rule for a second `/speak` that does not cancel the first.
  Complete sentences only. Ghost Doctor is not touched.
- **SP-16 20 fps experiment (last).** Only after SP-10 to SP-14 are measured. Side-by-side clip at 25 and 20 fps; it stays off unless the user approves it. 15 fps, 12.5 fps,
  Chatterbox Turbo and TensorRT are out of scope.

### Benchmark rules for every SP-10 to SP-16 task
Same recording, future, looksAge, sentence, hardware and model versions. At least 3 runs, the median reported; cold and warm kept apart.
Per task: cold first reply, warm first reply, later sentences, setup and background prep time, `mt.vae_decode` and the GPU-to-CPU copy, composite and encode,
peak VRAM and system RAM, queue waiting, and the time until the first clip plays on the phone (from `LabLog`). Savings of overlapping stages are not added twice.

### Modal cost rules (this round)
L4 only. No more CPU or RAM, no extra GPU container, no change to `scaledown_window`, session expiry or max containers. The GPU is not kept awake to hold features.
Features are rebuilt only on a cache miss. Background prep never retries without a limit and is skipped for a future that is not used. Billed GPU seconds
(setup, background renders, warm-up, live replies) are measured before and after and the estimated cost compared. Anything that raises recurring cost or lowers visible quality needs the user's yes first.

### Constraints kept
Word timing, exact looksAge, per-frame reference preparation, voice quality, 25 fps, the 256 px MuseTalk crop, 1440 x 1280 output, consent, under-18 protection,
data deletion, captions and every fallback. No change to the call UI, Ghost Doctor or other screens.
