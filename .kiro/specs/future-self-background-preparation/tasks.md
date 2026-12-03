# Tasks (future-self-background-preparation), revised 4 Dec, waiting for approval

- [ ] 0. Agree the button placement (A: under the progress line; B: top right) and the capsule design with the user.
- [ ] 1. Lab: `Session.cancel`, checks before every GPU stage, wipe sets the flag, grace (180 s without a poll) and deadline
      (`PREP_DEADLINE_S`, 900 s until measured) while building, `[setup] ready in` and `cancelled` log lines; tests (cancel stops
      at the next stage, grace, deadline, a finished session keeps its 15 min idle, extras cancelled).
- [ ] 2. Measure 3 normal builds per lab (Colab, Modal) from the new log line; set `PREP_DEADLINE_S` = 2 x the slowest; BUILD_LOG.
- [ ] 3. `PrepareStore` and `PrepareWorker` (upload once, poll every 10 s while building only, download, validate, announce once,
      expired without rebuild, capped network retries, cancel through `DELETE /lab/session/<id>`, exit-reason check); unit tests for
      the state machine, the exit-reason rule and the clip validation.
- [ ] 4. `LabController.upload()` enqueues the job and follows the store; reopening restores the state; no second job; the
      "Summon again?" question.
- [ ] 5. Notifications (channel, texts, progress, View progress, Cancel, completion deep link to the reveal, failure).
- [ ] 6. Candle screen button (agreed placement); "Delete my data" and `LabCacheWorker` respect the job.
- [ ] 7. Ready capsule: `ReadyCapsuleHost` in the app root, look, animation, tap to the connecting screen, dismiss, suppression rules,
      expiry check; previews; a Compose UI test that the screen under it keeps its bounds.
- [ ] 8. Build, install, phone test: background, Home, lock, swipe with and without the button, process kill, force stop, airplane
      mode for 1 and 4 min, cancel (and the lab log showing the stop), delete my data, capsule on another screen, during a call, in the
      background; Colab and Modal. BUILD_LOG with the billed-time comparison.
