# Tasks (future-self-background-preparation), revised 4 Dec, waiting for approval

- [ ] 0. Agree the button placement (A: under the progress line; B: top right) and the capsule design with the user.
- [x] 1. Lab (4 Dec): the GPU pool refuses work of a wiped session (`GuardedPool`), checks at the start and end of each build, wipe
      marks the session first, grace (180 s without a poll) and deadline (900 s until measured) while building, `[setup] ready in` (with
      the longest poll gap) and `cancelled` (with the measured latency) log lines. Tests `test_prep_cancel.py` (6); lab suite 218 pass.
      Not measured on a GPU yet: real cancellation latency, real poll gaps.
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
