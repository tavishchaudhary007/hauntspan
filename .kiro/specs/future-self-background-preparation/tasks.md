# Tasks (future-self-background-preparation), waiting for approval

- [ ] 0. Agree the button placement with the user.
- [ ] 1. Lab: building sessions are not wiped for idleness (idle timer from the build's end); test.
- [ ] 2. `PrepareStore` and `PrepareWorker` (upload once, poll, download, validate, notify, one re-open, capped retries, cancel); unit
      tests for the state machine and the clip validation.
- [ ] 3. `LabController.upload()` enqueues the job and follows the store; reopening restores the state; no second job.
- [ ] 4. Notifications (channel, texts, progress, View progress, Cancel, completion deep link to the reveal).
- [ ] 5. Candle screen button (agreed placement); "Delete my data" and `LabCacheWorker` respect the job.
- [ ] 6. Build, install, phone test: background, Home, lock, process kill, airplane mode for 2 min, cancel, delete my data, Colab
      and Modal. BUILD_LOG.
