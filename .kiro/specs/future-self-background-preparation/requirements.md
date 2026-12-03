# Future Self background preparation

User request 4 Dec, revised 4 Dec (cost controls, in-app ready capsule). Plan only: no code until the user approves.

## What happens today (read from the code)
- After the photo, `LabController.upload()` (owned by `FutureSelfViewModel`, run in its `viewModelScope`) sends the photo, the script video
  and the consent clip through the Worker (`POST /lab/setup`, or `/session/open` from the phone's cache), then polls `GET /build/<id>`
  every 3 s and downloads the clips into the phone cache. The candle screen (`BrewingContent` / `CalmLoop`) shows the progress.
- The lab's setup runs on its own thread (`setup_pool`, one worker), so it keeps going when the phone stops polling. Nothing stops it:
  closing or deleting the session wipes the folder, but `run_setup` / `run_build` carry on until a stage fails on a missing file.
- The session is wiped after 15 min without a request or 2 h after it was made. The idle timer counts from the last request even
  while building.
- When the ViewModel or the process dies, the polling and the downloads stop. Nothing is saved but the session id (`LabStore`).
- The app already has: WorkManager with Hilt workers, a foreground `dataSync` WorkManager job (the Requiem export), the
  `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE` and `FOREGROUND_SERVICE_DATA_SYNC` permissions, and `LabCacheWorker` (the daily
  background build of greetings and chips).
- The camera is released when the photo capture closes; the recorder stops after each take. Nothing records during the build.
- Modal (`lab_modal/app.py`): one L4 container at most, 8 CPU cores, 32 GiB, `scaledown_window=600`, `min_containers=0`. Every request
  (status polls included) restarts the 10 min scale-down window.

## Requirements

### Running in the background
- BP-1 The candle screen gets a "Continue in background" button (placement agreed with the user first). Its animation, look and
  progress stay as they are.
- BP-2 The preparation runs in a WorkManager job with a foreground notification (`dataSync`), not in the screen, Activity or
  ViewModel. Leaving Future Self, other screens, Home, another app and a locked phone never cancel it.
- BP-3 One job at a time: unique work name, KEEP. The job id, the lab (Colab or Modal), the session id, the phase (uploading,
  building, downloading, ready, failed, cancelled, expired), the progress, the stage line, `background` (the button was tapped) and
  `readyAt` are stored on the phone (DataStore), so the screen and a restarted process read the same state.
- BP-4 Reopening Future Self shows the stored state (the candle with the same progress, or the reveal when ready) and never starts a
  second job, upload, build or GPU run. Reconnecting to an existing session never starts another build. `LabCacheWorker` waits while
  a preparation runs.
- BP-5 Uploads happen once per take: a job that restarts after the upload finished polls the existing session instead.
- BP-6 Swipe-away:
  - After "Continue in background", a swipe from recents does not cancel.
  - Without it, a swipe from recents cancels the build when it is reliably detected (BP-6.1). When it cannot be told apart from a
    system kill, the job carries on and the lab's grace period and deadline (BP-14, BP-15) bound the cost.
  - BP-6.1 Detection: when the job starts again in a new process, it reads the app's last exit reason
    (`ActivityManager.getHistoricalProcessExitReasons`, API 30+, which is our minSdk). User-requested exits (a swipe on most phones,
    a force stop) cancel when `background` is false. A low-memory or other system kill continues.

### Failures, with no automatic rebuild
- BP-7 No network: the job waits for the network (WorkManager constraint) and resumes polling. The lab keeps building for the grace
  period (BP-14) only.
- BP-8 A lost or expired session (404, lab restart, grace or deadline cancel) is never rebuilt on its own. The phase becomes `expired`
  or `failed`, and the app asks: "Your future self faded before the ritual ended. Summon again?" with Try again and Not now. Only Try
  again starts a new build. Worker retries for network errors are capped (3 attempts, exponential backoff). Nothing restarts forever.
- BP-9 Valid completed assets are kept where the privacy and retention rules allow: clips already downloaded into the phone cache
  stay (400 MB cap, existing eviction). A Try again opens from the phone cache, so only the missing items are built.

### Cancel
- BP-10 Cancel (notification, or the screen) stops the Android job and the server work: the phone sends the existing
  `DELETE /lab/session/<id>`, which now also stops the build (BP-16). The saved take is kept.
- BP-11 Cancelling the main preparation also cancels the second future's avatar thread, the warm-up line, queued greetings, chip
  answers, fillers and think clips of that session, and stops `LabCacheWorker` for that take.
- BP-12 "Delete my data" cancels the job and the server work first, then deletes the session, the recordings, the generated clips and
  the cache, as today.

### Notifications (no face, voice, recording or health data in them)
- BP-13 While preparing: "Summoning your future self" / "Your future self is taking shape. You can continue using your phone.", with
  the real progress when the lab reports it, "View progress" (opens the candle screen) and "Cancel".
  - When ready, and the app is in the background or the phone is locked: "Your future self is waiting." / "The ritual is complete.
    Tap to meet yourself." Tap opens the Future Self reveal.
  - When ready and Hauntspan is open on another screen: the in-app capsule instead (BP-20), never both.
  - Ready is announced only after every required clip is downloaded and checked (present, at least a minimum size, an MP4 `ftyp`
    header, the count the lab listed).
  - On failure or expiry: "The ritual was interrupted" / "Open Hauntspan to try again." (no reason that names a face or an age).

### Bounding the GPU work (lab)
- BP-14 Grace period: a build with no status request for 180 s (3 min) is treated as abandoned and cancelled. The phone polls every
  10 s from the foreground job, so 180 s is 18 missed polls; that covers Doze-delayed network, a lift or tunnel, and a slow restart
  of the job. The grace period applies only while building.
- BP-15 Deadline: a build is cancelled when it runs past `PREP_DEADLINE_S`. Its value is set from measured builds: 2 x the slowest of
  at least 3 normal builds per lab, read from the `[setup] <sid> ready in <s> s` line (new, log only). Until those are measured it is
  900 s (15 min), above the longest normal build seen so far. The 2 h TTL stays. A finished session's 15 min idle timer is unchanged.
- BP-16 Cancellation is checked before every GPU stage (voice, aging, motion, idle loop, each filler, each think clip, each lip-sync
  base, each avatar piece). A running stage cannot be stopped half way, so the work stops at the end of the stage in progress.
  Closing or deleting the session (`DELETE /session/<id>`, `/session/close`, `DELETE /data`, the grace period, the deadline) sets
  the session's cancel flag before the wipe. No new Worker route is needed.
- BP-17 No heartbeat or keep-alive. The phone polls only while the phase is uploading or building, and stops at ready, failed,
  cancelled or expired. Downloads happen right after ready, then nothing.

### Cost and limits
- BP-18 One build per take, no extra GPU container, no GPU upgrade, no change to the CPU, RAM, cache limits or `scaledown_window`.
  Polling does not keep the container up longer than the build itself (BP-17).
- BP-19 Colab T4 and Modal L4 both work: the job talks to whichever lab the setup started on, always through the Worker.

### In-app ready capsule (user request 4 Dec)
- BP-20 When the preparation becomes ready while Hauntspan is in the foreground and the candle screen is not showing, a floating
  capsule appears at the top of the screen instead of an Android heads-up notification:
  - Look: a compact capsule inspired by the iPhone Dynamic Island, in Hauntspan's style: near-black purple background, a soft purple
    glow, the existing candle icon, a small call icon. Title "Your future self is ready.", subtitle "The ritual is complete."
  - It respects the status bar, the camera cutout and the safe areas, with smooth appear, expand and dismiss animations (no motion
    beyond a fade under reduced motion).
- BP-21 Tapping it opens the existing connecting call screen with the prepared session. It never connects by itself, and never
  repeats the recording, setup or generation.
- BP-22 It can be dismissed (swipe up or the close mark). Dismissed, the prepared Future Self stays reachable from its usual entry.
- BP-23 Never both the capsule and the Android ready notification. In the background or when locked, only the Android notification.
  It never shows during an active call (on-device or lab) or on the candle screen.
- BP-24 Shown only when every asset needed to connect is downloaded and checked (BP-13). If the session has expired when it is
  tapped, the app shows BP-8's question and starts no GPU build by itself.
- BP-25 One shared app-level Compose overlay, above all screens, with no layout shift and no change to any screen's look or
  position. No new foreground service, background job, request or GPU work: it reads the preparation state (BP-3).

### Unchanged
- BP-26 Consent and the under-18 rule: an under-18 refusal ends the job, deletes the take, and the app shows the existing message; the
  notification says only "Open Hauntspan".
- BP-27 The rendering quality, the real and on-device call UI, the `/speak` contract, Ghost Doctor and other screens.

## Approval conditions (user, 4 Dec)
- BP-28 Approved: cancellation, grace, deadline and no automatic rebuild. Safeguards:
  - "Continue in background" lets the build go on after a swipe; without it a swipe cancels when detected (BP-6).
  - Cancel stops the real server work. A lab test proves `DELETE /session/<id>` stops the running build after its stage and that its
    queued GPU work (fillers, think clips, lip-sync bases, avatars, warm-up, prerenders) never runs.
  - The grace period must not cancel a real build because Android delays polling: the lab logs the longest poll gap of every build
    (`[setup] <sid> ready in <s> s, longest poll gap <s> s`), and the phone test (task 8) includes Doze and a locked phone for 10 min.
    If any normal build shows a gap over 90 s, the grace period is raised before the phone side ships.
  - Cancellation latency is measured, not assumed: `[setup] <sid> cancelled (<why>) <s> s into the build, stopped <s> s after the
    cancel, at <stage>`.
  - Whether polling lengthens Modal's container life is measured on Modal (the usage page against the lab log), not assumed.
  - No duplicate uploads, builds or jobs; privacy, deletion and consent rules unchanged.
- BP-29 Second future (investigate only, show before building): making the second future's fillers, think clips and lip-sync base
  after the first future is ready. Switching futures must never fail or start another expensive build: until the second future is
  callable, the switch waits with a short line instead.
- BP-30 Ready capsule: approved placement and behaviour, subject to the final visual comparison. A tap on the capsule opens the
  connecting call screen and starts the call (the user's tap is the action). Preparation finishing never starts a call. "Ready" only
  when the selected future is callable. An expired session asks before any new build.
