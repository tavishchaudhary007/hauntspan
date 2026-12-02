# Lab call phone cache: design

## Lab (`lab-server/`)

- `archive.py` (new): `safe_name(name)` and `check_upload(name, size)` (extension allowlist png, mp4, npy, npz,
  safetensors, json, wav; refuses `..`, absolute paths, drive letters, backslashes, empty parts and oversize files);
  `safe_extract(zip, dest)` for zips (same checks, symlinks refused, total cap); `load_npy(path)` with
  `allow_pickle=False`.
- `voice_conds.py` (new): Chatterbox `Conditionals` <-> safetensors (each tensor under a flat key) + a JSON of scalar
  fields; never `torch.load` on phone data. CPU-testable with plain tensors.
- `server.py`:
  - Sessions: `last_used` on every request; the sweeper wipes after 15 min idle; `POST /session/close`.
  - `POST /session/open` (multipart: consent clip, voice_conds (optional), ages and declining as form fields): makes the
    session, keeps only the consent record (sha256, time, consent version) in memory and the clip in the session folder
    until the session ends; loads voice_conds once. Returns `{session_id, versions, missing}`.
  - `POST /session/bucket` (multipart, one bucket set: timeline, bucket, face, idle, raw filler takes): checked, stored,
    loaded once. Returns `{missing}`.
  - `POST /build` (multipart: the recording only when voice_conds or a face is missing) + `GET /build/{id}`: builds only
    the missing items in the background with the existing models; under-18 check on every face; returns
    `{done, error, items: {name: url}}`. Then the session's fillers are rendered with the exact age from the raw takes.
  - `/speak`: unchanged. The CPU ageing of sentence N+1 starts while the GPU renders N.
  - Fallbacks unchanged; each logs `[fallback] <stage>: <reason>` when it fires.
  - `/health`: `versions` per item kind (`voice_conds`, `face`, `idle`, `filler_take`) from the pinned commits plus a format
    version.
  - `/setup` stays for a phone with no cache.

## Worker

- `LAB_ROUTES` gains `POST /session/open`, `POST /session/bucket`, `POST /session/close`, `POST /build`,
  `GET /build/<id>`, `GET /health`. Prompts, rules and fallback untouched.

## App

- `futureself/lab/LabCache.kt` (JVM-testable): folder per recording hash, Gson `Manifest`, `bucket(looksAge)`,
  `plan(timelines, buckets, versions) -> CachePlan(present, missing)`, `store`, `touch`, `evict(perFuture = 6,
  total = 400 MB)`, `wipeAll`, `dropOtherRecordings`, safe file names.
- `LabClient`: `versions`, `openSession`, `uploadBucket` (raw multipart, retried alone), `build` + `buildStatus`,
  `closeSession`, download.
- `LabController`: a cache-first path for a phone with a valid saved take and the lab awake: open -> buckets -> build the
  missing ones (waits; the Reckoning loading covers it) -> store -> the call uses the new session id. `endCall` closes
  the session. Record again drops the old recording folder; Delete wipes the cache.
- `LabCacheWorker` (WorkManager, unmetered) queued after a successful `HealthSyncWorker` run.
- Timing in `LabLog`: time to first sentence, average per line, per-bucket upload size and time, cache on or off.

## Tests

- App: bucket rounding; cache hit skips /build; missing bucket triggers /build; LRU keeps 6; version change rebuilds;
  Delete wipes; no nearer bucket is used; safe names; store -> load byte-identical.
- Lab: archive safety; `allow_pickle=False` refuses a pickled array; safetensors round trip; /session/open and
  /session/bucket report missing items; /build builds only those; exact looksAge in the aged voice; 15 min idle wipe and
  close; uploaded items round trip byte-identical.

## Update 3 Dec design: PC-9

Shared code (gate)
- `FutureSelfViewModel.prepare()` computes the futures with: `snapshots = repository.observeAll()`, `chron` = the latest
  snapshot's `chronologicalAge`, `ToolContext(snapshots, chron, LocalDate.now(), lastNight)`, `ToolRegistry(ctx)`,
  `FutureAges.looks(reg, chron, result)`. `lastNight` is used only by the GET_LAST_NIGHT tool, not by `looks`.
- New `FutureAges.today(snapshots, today, lastNight = { null })` holds exactly those steps and returns
  `TodayLooks(chronological, looks)` or null while calibrating. `prepare()` calls it too, so there is one copy. The
  worker calls it with the same snapshots and `LocalDate.now()`.
- `LabCacheWorker` pre-renders fillers only when `today` returns the ages; it passes them as the call's `LabUpload`
  ages (same `coerceIn(10, 110)` and `max(age, chronological)` as the call). Otherwise it skips the fillers.

Lab
- `server.py`: `render_fillers(session, timelines)` shared by `/build` and the call; `/session/bucket` accepts
  `filler_clip_<name>.mp4` and marks those fillers done; `/build` returns each rendered clip and logs
  `[cache] filler <tl> <name> <seconds> s` and the per-bucket build time. `/health` versions gain `filler_clip`
  (the age-and-render code version). The nod's key uses no age.
- No change to `/speak`, `/session/open` or the idle wipe.

App
- `LabCache`: `fillerKey(tl, age, name)` for voiced clips, `nodKey(tl, bucket)`; `fillerPlan`; store;
  `evictOldFillers`; sizes count in the cap; `wipeAll` removes the folder.
- `LabCacheSync.open` uploads cached clips with the bucket set; `storeBuilt` also stores the clips; logs the per-bucket
  download time next to the upload and lab build times.
- `LabCacheWorker`: session handling unchanged (it still closes its session).

Tests
- Fillers reused only when exact looksAge and versions match; a looksAge change re-renders; the nod is reused across
  ages in the same bucket; Delete my data removes the fillers; the older day's set is deleted; clips count in the cap;
  the worker skips the pre-render when today's ages are not available; `FutureAges.today` gives what `prepare()` uses.
