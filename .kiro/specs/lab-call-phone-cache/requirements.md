# Lab call phone cache (faster calls)

Builds on future-self-reuse-recording (the take is recorded once and reused). Final decision of 2 Dec, replacing the
earlier drafts (the gesture library and the `realCall.wordTimedMotion` flag are dropped).

**Rule: realism first.** Only an exact copy of what the lab would rebuild from the same inputs and versions is cached.
Nothing may change how the call looks or sounds. The lab keeps nothing between sessions.

## PC-1 Motion (unchanged from today)

- Every answer line gets its own word-timed LivePortrait motion (nods on stressed words, blinks off them), its own
  MuseTalk prep and its own alpha matte, from that line's frames, with face detection and parsing on every frame.
- The failure paths stay exactly as they are (they are not part of the cache): the footage-driven motion fallback
  (RR-2.6) and the voice over the idle loop after 90 s. Each one, when it fires, logs one line with the stage and the
  reason, so we can see how often it happens. In a session opened from the cache there is no footage-driven base clip
  (the footage is not uploaded), so that fallback then fails and the line is reported as `{stage, error}`.

## PC-2 Cached on the phone (lossless reuse only)

Folder `future_lab_cache/<recording_sha256>/` in app-private storage excluded from Android backup:
- `voice_conds.safetensors`: Chatterbox speaker conditioning, built once from the saved recording.
- Per future (A, B) and 2-year bucket:
  - `face.png`: the SAM aged face.
  - `idle.mp4`: the packed-alpha 8 s idle clip the app plays while listening and between lines (its MuseTalk prep and
    matte are not cached or uploaded: nothing uses them).
  - Fillers: only what does not depend on the exact age (PC-3): the raw (un-aged) TTS take of each filler line
    (`filler_<name>.wav`).
- Sizes (estimates, measured on the first GPU run): face under 1 MB, idle clip about 3-5 MB, raw filler takes about
  0.3 MB, so about 5 MB per bucket set and 10 MB per call; voice_conds about 1-3 MB. 6 buckets x 2 futures is about
  60 MB, well under the 400 MB cap.
- `manifest.json`: recording hash, model versions per item, created and last-used time, size.
- A version change or a different recording rebuilds the item. At most 6 buckets per future (least recently used
  removed first), 400 MB in total.

## PC-3 Never cached (follows the exact age every call)

- The aged voice: parselmouth on every sentence with s = clamp((looksAge - realAge) / 50, 0, 1) and the exact looksAge.
- Therefore filler clips are not cached as finished clips (their voice is aged): each session ages the cached raw filler
  take with the exact looksAge and renders it like an answer line (its own motion, prep, matte, lip sync).
- The pumpkin, captions and "body of" text use the exact looksAge.

## PC-4 Buckets

- bucket = looksAge rounded down to an even number (81 -> 80, 82 -> 82).
- Missing bucket: built in the background after the daily sync (WorkManager, unmetered). If a call starts and today's
  bucket is missing, it is built during the Reckoning loading and the call waits. A nearer cached bucket is never used.

## PC-5 Speed that does not touch quality

- Cached items are loaded into the session once, at `/session/open`, not per line.
- While line N plays, line N+1 renders (TTS, aged voice, motion, MuseTalk, composite): the server already renders the
  next sentence while the phone plays the streamed one; the CPU ageing of N+1 overlaps the GPU work of N. Same NDJSON
  `/speak` contract. Sentences are split exactly as today.

## PC-6 Uploads, consent and safety

- Raw multipart/form-data, no base64. `/session/open` sends voice_conds and the consent clip; then one request per bucket
  set (`/session/bucket`); a failed bucket is retried on its own.
- `/build` builds only the missing items; the saved recording is uploaded only when voice_conds or a face is missing; the
  under-18 check runs on every face build. Built items come back for the phone to store.
- Consent: the lab keeps only the agreement record; the clip file is deleted at `/session/close` or after 15 min without a
  request, with everything else. Nothing goes to Google Drive.
- Plain data files only (png, mp4, npy, npz, safetensors, json), loaded with `allow_pickle=False`; every zip entry is
  checked against that extension allowlist and refused on path traversal (`..`, absolute path, drive letter, backslash),
  symlinks or oversize entries, on the lab and on the phone.
- Under-18 refusal and consent rules unchanged. No keys or tokens in logs or the repo.
- The Worker relays the new routes; the full `worker/ghost_doctor/worker.js` is handed over for pasting, with the Ghost
  Doctor prompts, rules and fallback unchanged.

## PC-7 Proof of no quality loss

- Unit test: a cached face, idle clip, raw filler take and voice_conds are byte-identical after store, upload and load to
  the items the build produced.
- Note: a fresh GPU rebuild of SAM or LivePortrait is not bit-for-bit repeatable on a GPU (non-deterministic kernels, fp16).
  The cache never mixes builds: a stored item is reused exactly as built, and a version change rebuilds it whole.
- BUILD_LOG: time to the first sentence and the average per line, with and without the cache, plus per-bucket sizes and
  upload times (measured on the first GPU run).

## PC-8 Not changed

Other screens and the call UI. Question chips stay per session (a later task).

## PC-9 Update 3 Dec: fillers rendered before the call (replaces the PC-2/PC-3 filler lines)

Lossless: the call renders the same clips it renders today. The earlier "no re-upload after a build" idea is dropped:
a background session cannot stay open until the call (the 15 min idle wipe stays), so the upload stays as it is.

### PC-9.1 Fillers rendered in the background
- After the daily sync, `LabCacheWorker` (unmetered, charging not required) also ages and renders each future's
  fillers through the full pipeline exactly as the call does: raw take -> parselmouth at the exact looksAge ->
  word-timed motion -> MuseTalk -> composite.
- Gate (task 13): the job pre-renders only when it computes today's looksAge with the very same code the Future Self
  screen uses (`FutureAges.looks`, shared, not copied) from the same inputs (the stored snapshots, the latest
  chronological age, today's date). If it cannot (no data, still calibrating, no recording), it skips the filler
  pre-render, and the call renders the fillers during the Reckoning loading as now. No GPU build on a guessed age, and
  no use of the last call's ages for fillers.
- Keyed to the inputs each clip uses:
  - Voiced fillers (`filler_remember`, `filler_sigh`, `filler_ah`) use the exact looksAge (aged voice), the bucket
    face and the raw take: `fillers/<future>_<exact looksAge>_<name>.mp4`.
  - The silent nod (`filler_nod`) is `silent_segment(idle clip, 0.0, 2.0 s)`: it uses only the bucket's idle clip,
    with no voice and no age. Keyed to future plus bucket: `fillers/<future>_b<bucket>_nod.mp4`.
  - `<exact looksAge>` is the looksAge to one decimal, the value the aged voice uses.
- A clip is reused only when its key matches and the model versions in `manifest.json` match what the call needs
  (voiced clip: voice_conds, face, idle, filler_take, filler_clip; nod: face, idle, filler_clip). Otherwise the call
  renders it whole, as now. A voiced filler made for another age is never reused.
- Only the current day's voiced set is kept per future; older voiced sets are deleted when a new one is stored. The nod
  stays with its bucket (removed with the bucket). All clips count in the 400 MB cap.
- The raw un-aged takes stay cached (`filler_<name>.wav`) as the source for any re-render.
- A call that starts before the clips are ready renders them during the Reckoning loading, as now.
- A cached clip is sent with the bucket set (`/session/bucket`, as `filler_clip_<name>.mp4`) and the lab skips rendering
  that filler.

### PC-9.2 Timings
- `[cache]` lines on the phone and in the lab log, per bucket: size, download time, upload time and the lab build
  time for the same bucket (upload time is logged against build time); per filler line: render time; call setup time
  with and without cached fillers.
- BUILD_LOG records them (measured on the first GPU run; until then "not measured").

### PC-9.3 Not changed
Word-timed motion per answer line, the aged voice on every sentence at the exact looksAge, the existing fallbacks, the
upload of cached items at the start of a call, the 15 min idle wipe, the call UI, other screens, Ghost Doctor and the
safety rules. "Delete my data" and "Record again" also remove the fillers (whole folder / old hash folder).
