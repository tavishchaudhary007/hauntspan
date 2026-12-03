# Design (future-self-background-preparation)

## Android
- `PrepareStore` (DataStore, new): `{jobId, lab: colab|modal, sessionId?, phase, progress, stage, line, startedAt, reopened: Boolean,
  error?}`. Written by the worker only; read by `LabController` as a Flow.
- `PrepareWorker` (new `@HiltWorker` `CoroutineWorker`, unique name `FutureSelfPrepare`, `ExistingWorkPolicy.KEEP`, network
  CONNECTED, expedited where allowed, `setForeground` with `FOREGROUND_SERVICE_TYPE_DATA_SYNC`, same pattern as `RequiemExportWorker`):
  1. If the store has a session: poll it (`GET /build/<id>`). Else upload through `LabCacheSync.open(up)` (the same call the
     screen makes today) and store the session id right away (BP-5).
  2. Poll every 3 s; update the store and the notification (determinate when the lab reports progress).
  3. On done: `storeBuilt`, download the listed clips, validate them, write `phase = ready`, post the "waiting" notification, then
     enqueue `LabCacheWorker` (greetings and chips, as today).
  4. A 404 on the session: one re-open from the saved take (`reopened = true`), then failure.
  5. `isStopped` (cancel): close the session, `phase = cancelled`, remove the notification.
- `LabController.upload()` enqueues the worker instead of polling in `viewModelScope`; its UI follows `PrepareStore` (same
  `LabStep.UPLOAD / BREWING / DONE / FAILED`, same progress fields), so the candle screen looks the same.
- Candle screen: one added "Continue in background" button (placement to agree); it navigates back (the job keeps running).
- Notifications: a new low-importance channel "Future Self"; actions "View progress" (deep link to the candle screen) and "Cancel"
  (`WorkManager.createCancelPendingIntent`); completion tap opens Future Self at the reveal. Android 13+: the existing permission
  request; without it the job still runs and the app shows the state in-app.
- `LabStore.deleteAll` and "Delete my data" call `WorkManager.cancelUniqueWork` first and clear `PrepareStore`.
- `LabCacheWorker` returns early while `PrepareStore.phase` is uploading or building.

## Worker (Cloudflare)
- No new routes: `/lab/setup`, `/lab/session/open`, `/lab/build/<id>`, `/lab/setup/<id>`, `DELETE /lab/session/<id>` and the Modal
  equivalents exist. The Modal limits (10 calls a day, 1 open session per device) count this build once, as today.

## Lab server (small)
- `SessionStore.sweep`: a session that is still building (`not done and error is None`) is never wiped for idleness; its 15 min idle
  timer starts when the build ends (or fails). The 2 h TTL still applies, so nothing lives forever.
- No new job API: `/build/<id>` already reports `{progress, stage, done, error, items}` and the build runs on `setup_pool` without the phone.

## What happens when
| Event | Result |
|---|---|
| User taps "Continue in background", goes Home, locks the phone | The job keeps running with its notification. |
| Process killed by Android | WorkManager restarts the job; it polls the stored session (no new upload). |
| User swipes the app away from recents | The foreground job usually keeps running; on phones that kill it, it restarts as above. |
| Force stop | Android stops all of the app's work and alarms; nothing runs until the app is opened. The lab keeps building. On reopening, Future Self reads the store and resumes polling the same session (no new upload), if the session still exists. If it was wiped (more than 15 min after the build ended), one re-open from the saved take, then failure. |
| No internet | The job waits for the network; the lab keeps building; polling resumes. |
| Lab restart or expired session | One re-open from the saved take, then the failure notification. |
| Cancel | Session closed, job stopped, take kept. |
| Delete my data | Job cancelled, then everything deleted, as today. |

## Modal cost
- Same GPU work as today: one build per take. Lost-session re-opens are capped at one, which in the worst case costs one more build.
  No keep-alive: the container still scales down 10 min after the last request. Polling every 3 s while building keeps the container up,
  as the screen does today. The idle-sweep fix keeps a build that the phone stopped polling from being thrown away and rebuilt, so it can
  save a rebuild.
