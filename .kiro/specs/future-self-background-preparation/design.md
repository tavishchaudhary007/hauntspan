# Design (future-self-background-preparation), revised 4 Dec

## Android
- `PrepareStore` (DataStore, new): `{jobId, lab: colab|modal, sessionId?, phase, progress, stage, line, startedAt, readyAt?,
  background: Boolean, announced: none|capsule|notification, error?}`. Written by the worker (and `background` by the button);
  read by `LabController` and the app overlay as a Flow.
- `PrepareWorker` (new `@HiltWorker` `CoroutineWorker`, unique name `FutureSelfPrepare`, `ExistingWorkPolicy.KEEP`, network
  CONNECTED, expedited where allowed, `setForeground` with `FOREGROUND_SERVICE_TYPE_DATA_SYNC`, same pattern as `RequiemExportWorker`):
  1. New process check (BP-6.1): if the store says building and `background` is false, read the last exit reason. A user-requested
     exit cancels (step 6). Anything else continues.
  2. If the store has a session: poll it (`GET /build/<id>`). Else upload through `LabCacheSync.open(up)` (the same call the screen
     makes today) and store the session id right away (BP-5).
  3. Poll every 10 s; update the store and the notification (determinate when the lab reports progress). Stop polling at any end
     phase (BP-17).
  4. On done: `storeBuilt`, download the listed clips, validate them, write `phase = ready, readyAt`, then announce once
     (`announced`): the capsule if the app is in the foreground and not on the candle screen, else the Android notification.
     Then enqueue `LabCacheWorker` (greetings and chips, as today).
  5. A 404 or a lab-side cancel (`error = "cancelled: grace"` / `"cancelled: deadline"`): `phase = expired`, failure notification,
     no rebuild (BP-8).
  6. Cancel (`isStopped`, the notification action or the screen): `DELETE /lab/session/<id>`, `phase = cancelled`, remove the
     notification, cancel `LabCacheWorker`'s unique work for this take.
- `LabController.upload()` enqueues the worker instead of polling in `viewModelScope`; its UI follows `PrepareStore` (same
  `LabStep.UPLOAD / BREWING / DONE / FAILED`, same progress fields), so the candle screen looks the same. `expired` shows the
  "Summon again?" question; Try again enqueues a new job, opening from the phone cache.
- Candle screen: one added "Continue in background" button (placement to agree); it sets `background = true` and navigates back.
- Notifications: a new low-importance channel "Future Self"; actions "View progress" (deep link to the candle screen) and "Cancel"
  (`WorkManager.createCancelPendingIntent`); completion tap opens Future Self at the reveal.
- `LabStore.deleteAll` and "Delete my data" cancel the job (which closes the session) first and clear `PrepareStore`.
- `LabCacheWorker` returns early while `PrepareStore.phase` is uploading or building.

## Worker (Cloudflare)
- No change. Cancel uses the existing `DELETE /lab/session/<id>`; status uses `GET /lab/build/<id>` and `/lab/setup/<id>`. The
  Modal limits (10 calls a day, 1 open session per device) count this build once, as today.

## Lab server
- `Session.cancel` (a `threading.Event`, new). `SessionStore.wipe` sets it before deleting the folder.
- `check(s)` before every `gpu.submit` in `run_setup`, `run_build`, `render_think_clips`, `prepare_lip_bases`, the avatar
  background thread, the warm-up line and `/prerender`: raises `Cancelled` when the flag is set. A cancelled build ends with
  `error = "cancelled: <why>"` and logs `[setup] <sid> cancelled (<why>) after <s> s, at <stage>`.
- `SessionStore.sweep`, while building (`not done and error is None`):
  - grace: `now - last_poll > PREP_GRACE_S (180)` cancels and wipes (`last_poll` is set by `GET /setup|/build/<id>` only);
  - deadline: `now - build_started > PREP_DEADLINE_S (900 until measured)` cancels and wipes.
  - The 15 min idle wipe does not apply while building (grace and deadline replace it there); it starts when the build ends.
  - The 2 h TTL still applies.
- `[setup] <sid> ready in <s> s` (log only) on every finished build, to set `PREP_DEADLINE_S` from measured builds.
- The sweeper thread already runs every 60 s on both labs; it is not a request, so it does not restart Modal's scale-down window.

## What happens when
| Event | Result |
|---|---|
| "Continue in background", then Home, another app, lock | Keeps running with its notification. |
| Home or lock without the button | Keeps running (the job is the same; only a swipe is treated differently). |
| Swipe from recents after the button | Keeps running; if the phone kills the job, WorkManager restarts it and it polls the same session. |
| Swipe from recents without the button | Cancelled on the restart when the exit reason says user-requested. If the phone gives no clear reason, it continues, bounded by the deadline. |
| Force stop | Nothing on the phone runs until the app is opened. The lab cancels the build after 3 min without a poll. On reopening: "Summon again?" |
| Process killed by Android (memory) | WorkManager restarts the job; it polls the stored session (no new upload). |
| No internet under 3 min | Polling resumes; the build carried on. |
| No internet over 3 min | The lab cancelled the build; the app asks "Summon again?" |
| Lab restart or expired session | `expired`; failure notification; "Summon again?" No automatic rebuild. |
| Cancel | Session closed, GPU work stops after the stage in progress, queued extras dropped, take kept. |
| Delete my data | Job and server work cancelled, then everything deleted, as today. |

## What can be stopped (lab stages, from the code and the 4 Dec logs)
| Stage | Usual length on the T4 | Stoppable |
|---|---|---|
| Voice (Chatterbox conds) | a few s | after it |
| Aging, per future | a few s | after it |
| Motion (LivePortrait idle), per future | 13-16 s | after it |
| Idle loop / lip-sync base, per future | 34-42 s | after it (the longest piece) |
| Each voiced filler | about 15-20 s | between fillers |
| Avatar, first future | 31 s | between pieces |
| Avatar, second future (background) | 20 s | already yields; now also on cancel |
| Warm-up line | 5-80 s | before it starts |
So after a cancel the GPU stops within one stage: usually under 20 s, at most about 40 s (one idle loop).

## Modal cost (prices read 4 Dec from third-party copies of modal.com/pricing; Modal's own page did not load here)
- Our container: L4 $0.000222/s + 8 cores x $0.0000131/s + 32 GiB x $0.00000222/s = **about $0.000398/s ($0.024 a minute, $1.43 an
  hour)**, billed while the container is up, busy or idle, including model loading and the 10 min idle window.
- Update 4 Dec: the idle window is now 2 min (`scaledown_window=120`, about $0.05 a scale-down); the 600 s in the table below read 120 s.
- The 10 min idle window after the last request costs about **$0.24** every time the container scales down. It is often the largest
  item; it is kept as the user asked.
- B = one full build in seconds (not measured end to end yet; BP-15 logs it). L = model loading at a cold start.

| Case | Billed container time | vs. today |
|---|---|---|
| Completed, call soon after | L + B + call + 600 s | same |
| Completed, no call | L + B + downloads (seconds) + 600 s | same |
| Cancelled at time t | L + t + one stage (under 40 s) + 600 s | today the build runs to B: saves B - t - one stage |
| Abandoned (force stop, no network) at t | L + t + 180 s + one stage + 600 s | today B + 600 s: saves when B > t + 180 s |
| Lost session, user taps Try again | a second L + B' + 600 s, only on the user's tap; B' is smaller (built from the phone cache) | today one automatic re-open |
| Polling | 0 extra while building (the container is busy anyway); polling stops at the end phase | same |

- Polling every 10 s instead of 3 s does not change billed time (the build keeps the container up), but cuts requests by 70 %.
- Second future and optional assets: the second future's avatar is already deferred to the background after "ready". Its fillers and
  think clips are built before "ready" today. Deferring them would change when the second future is callable, so it is listed as an
  option for the user, not built. With BP-11 they are cancelled with the main build.

## In-app ready capsule (BP-20 to BP-25)
- Where: one `ReadyCapsuleHost` composable in the app root (`MainActivity`'s `setContent`), drawn in a `Box` above the `NavHost`, so
  it floats over every screen and cannot move anything.
- Placement: top centre, `WindowInsets.safeDrawing` top (status bar and cutout) + 8 dp. Width wraps its content, at most
  `min(360 dp, screen - 32 dp)`. Height 64 dp expanded, 36 dp compact.
- Look: rounded 32 dp capsule, background `#120A1C` at 96 % with a 1 dp `#8B5CF6` hairline at 35 % and a soft purple outer glow
  (a blurred 12 dp shadow); left: the existing candle icon (24 dp, with its flicker); centre: title in Special Elite 15 sp, white,
  subtitle 12 sp at 70 % white; right: a 32 dp round button with a phone icon on `#6D28D9`. All text one line, ellipsis.
- Animation: appears as a 36 dp dot that grows into the compact pill (scale 0.6 to 1, alpha 0 to 1, 220 ms, ease-out), then expands
  to the full capsule (width and height with a spring, 320 ms). After 8 s it shrinks back to the compact pill (candle + phone icon)
  and stays until tapped or dismissed. Dismiss: swipe up or the close mark, it shrinks into a dot and fades (180 ms). Reduced
  motion: a fade only. Its size changes inside its own overlay layer only.
- Tap: if `readyAt` is within the lab's keep time (Colab: the session's 15 min idle after ready; Modal: the 2 min scale-down, `scaledown_window=120` since 4 Dec), it
  navigates to Future Self in `Phase.LAB_CALL` with `LiveState.CONNECTING` on the stored session (the existing connecting screen).
  Otherwise it shows BP-8's question. The capsule itself never sends a request.
- Suppressed: on the candle screen, during any call (`Phase.CALL` or `Phase.LAB_CALL`), in the background or locked (the
  Android notification is used), and once `announced` is set. Dismissed means `announced = capsule`; the reveal stays on the
  Future Self entry.
- Note on "never connects by itself": today the connecting screen opens the Gemini socket as soon as it shows. The tap on the capsule
  is the user's action that starts it, which is the same as tapping "Call" today.
