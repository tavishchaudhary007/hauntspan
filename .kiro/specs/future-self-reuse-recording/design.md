# Future Self: reuse the recording, design

- `futureself/lab/SavedRecording.kt` (JVM-testable, Gson + MessageDigest):
  - `ConsentRecord(version, name, line, recordedAtMs, consentSha256)`.
  - `SavedRecording(dir)`: `consent`, `video`, `photo`, `record` files; `save(name, line, now)`, `load()`, `valid(version)`,
    `forget()` (deletes the record only), `delete()` (deletes all four).
  - `SetupEntry.firstStep(reusable)`: `UPLOAD` when reusable, else `CONSENT_LINE`.
- `LabConstants.CONSENT_VERSION = 1`.
- `LabController`:
  - `begin()`: checks the saved recording off the main thread; valid -> `upload()` with the saved files (no screens),
    else the consent screen as today.
  - `recordAgain()`: `forget()`, then the consent screen.
  - `upload()`: writes the record before sending when this is a new take; on the under-18 refusal deletes the saved
    recording; on success no longer deletes the recordings.
  - `LabUi.savedRecording` (for the "Record again" option), refreshed at start, after a take, after delete.
  - `canReuse()`.
- `FutureSelfViewModel.callBest`: when the lab is configured, the mic is allowed, the lab is awake, there is no session
  and the recording can be reused, open the lab setup (which goes straight to brewing) instead of the fallback call.
- `RevealContent`: an optional `onRecordAgain`, a small text button under the existing buttons.
- "Delete my face and voice" already deletes the whole setup folder, so the record goes with it.
