# Faster lab call replies: design

## Flags

Notebook step 1 gets `LAB_FP16=True`, `LAB_OVERLAP=True`, `LAB_NVENC=True`, `LAB_TRT=False` (env vars read by `models_real.py` and
`server.py`; documented as lab.fp16, lab.overlap, lab.nvenc, lab.trt). Each task is behind its own flag, so the benchmark cell can
turn one off and compare.

## SP-1 timing and the benchmark

- `lab-server/timing.py` (new, pure): `StageTimer` with `stage("musetalk.detect")` context managers, nested names, a thread-safe
  total per name, and a `contextvars` slot for the active request. `gpu` and `cpu` pools become `CtxPool` (a ThreadPoolExecutor that
  runs each task in the submitter's copied context), so a substage inside a GPU thread lands on the right request.
- Instrumented (same code, only timers added): `voice.py` (tts), `aged_voice` (age_voice), `motion.py` (lp.source, lp.animate,
  lp.pasteback), `lipsync.py` (mt.detect, mt.parse, mt.vae_encode, mt.whisper, mt.unet, mt.vae_decode, mt.blend, mt.write),
  `composite.py` (comp.segment, comp.pack, comp.encode). First audio = TTS + aged voice done; first lip-synced frame = the first
  blended MuseTalk frame; clip ready = the composite finished.
- The existing `[speak] ... summary:` line gets the substages. The notebook gets cell 7d: it renders one fixed line N times with
  the flags the user sets, prints a table (stage, seconds, share), peak VRAM and the batch sizes, and saves each output to
  `/content/compare/<name>.mp4`.

## SP-2 float16

- `voice.py`: `ChatterboxVoice.speak` wraps `model.generate` in `torch.autocast("cuda", dtype=torch.float16)` when `LAB_FP16`.
  The S3Gen vocoder stays float32 if autocast gives clicks: a `_fp32_modules` list, named in the BUILD_LOG after the first run.
  A quick check in cell 7d: NaN or clipping in the WAV (`np.isfinite`, peak) is reported next to the table.
- The benchmark saves `fp32` and `fp16` clips of the same line for a side-by-side check.

## SP-3 once, not per line

- `motion.py` `Animator`: a `SourceCache` keyed by the face file's sha256 holds what LivePortrait derives from the source image
  (crop, appearance feature, source keypoints). Wrapped around LivePortrait's own functions, which live in the Colab clone and not in
  this repo, so the wrap is written against the pinned commit and guarded: if a name is missing the cache is off and a log line says so.
  Check: the same line rendered with and without the cache must match pixel for pixel (cell 7d does the diff).
- Warm-up: `RealModels.warmup(session)` once per process, after the first `/build` finishes: one dummy line ("Hm.") through
  tts, motion, lip sync and composite on that session's face; output deleted; seconds logged. Also probes the batch sizes (SP-4).

## SP-4 batching

- `lipsync.py`: new `_avatar` path with batched stages: landmarks (see below), face parsing on a batch of crops (the BiSeNet net in
  MuseTalk's `FaceParsing` called on stacked 512 px crops instead of one PIL image per frame), VAE encode on stacked 256 px crops.
  The per-frame blend and writing stay on the CPU. The old per-frame path stays as the flag-off and failure fallback.
- Face detection: today MediaPipe on the CPU, one frame at a time (it is the face box rule `face_box`). The plan is to try, in this
  order, measured by the baseline: (a) the same MediaPipe in a small thread pool; (b) a batched GPU landmark model (onnxruntime-gpu,
  already in the lab for LivePortrait's insightface) with the same box rule. Whichever is faster at an acceptable box difference
  is used; the box difference (pixels) is logged in cell 7d.
- Batch sizes: `probe_batches()` tries descending sizes with a dummy tensor, catches `torch.cuda.OutOfMemoryError`, keeps the
  largest that leaves a VRAM margin, logs GPU name and sizes. Used for MuseTalk's UNet batch and the VAE batches. LivePortrait's own
  batching stays whatever its pipeline allows; if it has no batch option, said so in the BUILD_LOG.
- `torch.compile`: tried on the MuseTalk UNet at warm-up, kept only if the warm-up compile finishes and a timed run is faster.

## SP-5 NVENC

- `composite.py`: `pick_encoder()` runs once at start: a 1-frame `ffmpeg -f lavfi ... -c:v h264_nvenc -f null -`. Result cached and
  logged (`encoder: h264_nvenc` or `encoder: libx264, nvenc not available: <first stderr line>`). Command for NVENC:
  `-c:v h264_nvenc -preset p4 -rc vbr -cq 21 -b:v 0 -pix_fmt yuv420p` (same 1440x1280 packing). Any failure at encode time retries that
  clip once with libx264. `LAB_NVENC=False` forces libx264.
- Fewer passes: `lipsync.py` can hand its blended frames to the compositor as an iterator instead of writing an mp4v and re-encoding;
  the old file path stays for the fallbacks and the filler/idle code that call `composite(person_video, ...)`.

## SP-6 overlap

- `render_sentence` is split into phase A (Chatterbox TTS, aged voice) and phase B (LivePortrait, MuseTalk, composite). `run_speak_job`
  starts phase A of sentence N+1 as soon as phase A of N is done, in a second lane (`gpu_tts`, one worker), while phase B runs on
  the one MuseTalk lane (`gpu`, one worker, so two lip-syncs can never overlap). Cancellation checks between stages stay.
- VRAM guard: `torch.cuda.mem_get_info()` before starting phase A of N+1; under a floor (default 2.5 GB) it waits for phase B.
  Peak allocated is logged per request. Flag `LAB_OVERLAP`.
- Honest expectation: the gain is the CPU-bound parts (aged voice, detect, blend, encode) and TTS filling GPU gaps; a GPU-bound stage
  does not get faster.

## SP-7 shorter replies

- `LivePrompts.system(look, other, textMode)`: when `textMode` (the lab call) it adds the length rule. Ghost Doctor and the on-device
  call use other callers and are unchanged. Test: the prompt for the lab call contains the rule; the other prompts are byte-identical.

## SP-8 before the call

- Phone (`lab/` package):
  - `LabCache` keys: `greeting/<future>/<age1>`, `chip/<future>/<age1>/<sha8 of chip text>`, `think/<future>/<bucket>/<n>`; kinds
    `greeting`, `chip`, `think_clip` with versions; same store, LRU, cap and `wipeAll` as the fillers. Only today's greeting and chip
    sets are kept (like the voiced fillers).
  - `LabCacheWorker` (after the daily sync, same `FutureAges.today` gate): `ScriptsClient` asks the Worker for the greeting and the
    chip answers, then `LabClient.prerender` (existing route) renders them in the open session, then the clips are downloaded and stored.
    Texts are stored with the clip (`.captions.json`) like today's prerendered chips.
  - Call start: a cached greeting plays as the first answer; Live is sent a context line that it already greeted (no
    `LivePrompts.CONNECTED` greeting request). No cache: today's behaviour.
  - Chip tap: a cached chip clip plays at once (the existing `playNow` path); else today's path.
  - Thinking clips: `Clip.Think` in `PlaybackPlanner`; played after the second filler while an answer is pending, before idle, only
    while no answer clip has arrived. `MAX_FILLERS` stays 2.
- Worker: a new route `POST /script` (app token): one Gemini text call with a system prompt the app sends and a size limit, model
  list as for Ghost Doctor chat. Ghost Doctor routes, prompts, rules and fallback untouched. The full worker.js is handed over to paste.
- Lab: `/build` also renders the thinking clips per bucket: `life.track` with a look-down pose preset and a slight sigh (chest and
  shoulder rise, mouth closed, no voice), composited like the nod. Items `think_<n>` per bucket in the cache, version `think_clip`.
  The greeting and chip answers use the existing `/prerender` (sentences in, clip URLs out), so `/speak` is untouched.

## SP-9 TensorRT (optional)

- Not started unless asked after SP-1 to SP-8. `LAB_TRT` default off.

## Tests (PC, fakes)

- Lab (pytest): `timing.StageTimer` totals and the summary line; fp16 off = the same calls as today; NVENC probe ok / fails / render
  failure falls back once to libx264 (fake ffmpeg runner); the SourceCache hit and rebuild on a new bucket; overlap never runs two
  lip-syncs at once (a fake lane counter) and cancels between stages; warm-up runs once per process; batch probe picks the largest
  size under a fake OOM.
- App: cache keys and reuse rules for greeting, chip and think clips (looksAge, text, version), Delete wipes them, cap counts them;
  the lab-call prompt has the length rule and the others are unchanged; the planner plays a thinking clip after two fillers and the
  filler limit is unchanged.
- GPU checks (yours, cell 7d): pixel diff of cached vs uncached LivePortrait source features, fp16 vs fp32 clip, batched vs per-frame
  box difference, per-stage table before and after each flag.

## Round 2 design (3 Dec evening, PLAN not approved)

**Prerender fault (SP-10.5).** `server.py` `background_render`: `for _ in range(BG_TRIES)` counts a try when `s.render_lock.acquire(timeout=0.5)` fails and when `call_busy` is
true after the lock is taken. The 140 s `warm_up` (line 801-856) holds `render_lock`, so both futures' prerender jobs used 30 tries in 15 s. Change: a try counts only on
`SpeakCancelled`; lock waits and busy waits sleep inside one deadline (`BG_DEADLINE_S`, 600 s); the give-up line names the reason (`deadline`, `cancelled N times`).

**Avatar prep (SP-10).** `LipSyncer.prepare_avatar(base, should_yield)` runs `_read`, `_boxes`, then `_prepare` in 25-frame chunks (the batched functions in `musetalk_fast.py` are
unchanged, so each frame is still detected and parsed), calls `should_yield()` between chunks and returns a partial result nowhere: an interrupted prep is dropped and redone whole
(a half avatar is never used). `_avatar` keeps the cache dict but keys it by `sha256(video)` plus a `PREP_VERSION` string; `drop_avatar(key)` is called from the session
close, expiry and delete paths. `server.py` `prepare_lip_bases` makes the loop, then calls `models.prepare_avatar` for the first future; a post-setup job does the second under
the `call_busy` check. Both run on the GPU lane (`gpu.submit`) so they never overlap a lip sync. One retry, then the lazy path stays as it is.
Memory per future: latents 3-7 MB (VRAM, fp16/fp32), masks about 30 MB, frames about 150 MB RAM.

**VAE decode (SP-11).** `_unet_decode` times `decode_latents` as `mt.vae_decode`, which includes the `.cpu().numpy()` copy. A split into `mt.vae_decode_gpu` and `mt.vae_copy` is added
(both synchronized by `timing`). The experiments run in a benchmark cell with the same input; only wins are made the default, with warm-up in `probe_batches` time.

**Matte and pack (SP-12).** `Compositor.matte_for(index)` returns a cached 720 x 1280 matte per idle frame (computed from the un-lip-synced loop frame, or the lip-synced
one for the first use when the side-by-side says the original is not safe). `pack_frame` gets a torch version (`pack_frame_gpu`) behind a flag; the CPU function stays and is the fallback on any error.

**Frames, not a file (SP-13/14).** `LipSyncer.lipsync_frames(base, start, audio)` is a generator of blended BGR frames. A bounded `queue.Queue(maxsize=2 batches)` feeds a
compositor thread that packs, writes to ffmpeg's stdin (audio from the WAV as before) and finishes the MP4. A cancel sets one event; both sides stop and the ffmpeg process is killed.
The old `lipsync()` plus `composite()` stays behind the flag `frame_queue` (default on only after the benchmark).

**Gemini first sentence (SP-15).** `LabController.onText` already receives text as it streams; a log-only change records the time of the first sentence end and of `turnComplete`.
If built: the first sentence goes in a `/speak` with `more=true`; the lab keeps the job open for the rest instead of cancelling it (needs a contract note and a test with the pile-up fix).

**Data and cost.** Nothing new is persisted. Billed seconds come from the lab's `[timing]` lines plus Modal's dashboard.
