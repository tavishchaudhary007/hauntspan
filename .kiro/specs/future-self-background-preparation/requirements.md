# Future Self background preparation

User request 4 Dec. Plan only: no code until the user approves (and agrees the button placement).

## What happens today (read from the code)
- After the photo, `LabController.upload()` (owned by `FutureSelfViewModel`, run in its `viewModelScope`) sends the photo, the script video
  and the consent clip through the Worker (`POST /lab/setup`, or `/session/open` from the phone's cache), then polls `GET /build/<id>`
  every 3 s and downloads the clips into the phone cache. The candle screen (`BrewingContent` / `CalmLoop`) shows the progress.
- The lab's setup already runs on its own thread (`setup_pool`), so it keeps going when the phone stops polling. But the session is wiped
  after 15 min without a request, counted from the last request even while it is still building: a phone away for 15 min mid-build
  loses the whole build.
- When the ViewModel or the process dies, the polling and the downloads stop. Nothing is saved but the session id (`LabStore`).
- The app already has: WorkManager with Hilt workers, a foreground `dataSync` WorkManager job (the Requiem export), the
  `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE` and `FOREGROUND_SERVICE_DATA_SYNC` permissions, and `LabCacheWorker` (the daily
  background build of greetings and chips).
- The camera is released when the photo capture closes; the recorder stops after each take. Nothing records during the build.

## Requirements
- BP-1 The candle screen gets a "Continue in background" button (placement agreed with the user first). Its animation, look and
  progress stay as they are.
- BP-2 The preparation runs in a WorkManager job with a foreground notification (`dataSync`), not in the screen, Activity or
  ViewModel. It survives leaving Future Self, other screens, Home, another app and a locked phone.
- BP-3 One job at a time: unique work name, KEEP. The job id, the lab (Colab or Modal), the session id, the phase (uploading,
  building, downloading, ready, failed, cancelled), the progress and the stage line are stored on the phone (DataStore), so the screen
  and a restarted process read the same state.
- BP-4 Reopening Future Self shows the stored state (the candle with the same progress, or the reveal when ready) and never starts a
  second job, upload, build or GPU run. `LabCacheWorker` waits while a preparation runs.
- BP-5 Uploads happen once per take: a job that restarts after the upload finished polls the existing session instead.
- BP-6 Failures: no network waits for the network (WorkManager constraint) and resumes polling; the lab keeps building meanwhile. A
  lost session (lab restart, expiry) gets at most one automatic re-open from the saved take, then the job stops with a failure
  notification. Worker retries are capped (3 attempts, exponential backoff). Nothing restarts forever.
- BP-7 Notifications (no face, voice, recording or health data in them):
  - While preparing: "Summoning your future self" / "Your future self is taking shape. You can continue using your phone.", with the
    real progress when the lab reports it, "View progress" (opens the candle screen) and "Cancel".
  - When ready: "Your future self is waiting." / "The ritual is complete. Tap to meet yourself." Tap opens the Future Self reveal.
    Sent only after every required clip is downloaded and checked (present, at least a minimum size, an MP4 `ftyp` header, the
    count the lab listed).
  - On failure: "The ritual was interrupted" / "Open Hauntspan to try again." (no reason that names a face or an age).
- BP-8 Cancel (notification or screen) stops the job, closes the lab session (`DELETE /session/<id>`) and keeps the saved take.
- BP-9 "Delete my data" cancels the job first, then deletes the session, the recordings, the generated clips and the cache, as today.
- BP-10 Consent and the under-18 rule are unchanged: an under-18 refusal ends the job, deletes the take, and the app shows the
  existing message; the notification says only "Open Hauntspan".
- BP-11 Cost: one build per take, no extra GPU container, no GPU upgrade, no keep-alive. The 400 MB cache cap and retention rules hold.
- BP-12 Colab T4 and Modal L4 both work: the job talks to whichever lab the setup started on, always through the Worker.
- BP-13 Unchanged: the rendering quality, the real and on-device call UI, the `/speak` contract, Ghost Doctor, other screens.
