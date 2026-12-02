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
