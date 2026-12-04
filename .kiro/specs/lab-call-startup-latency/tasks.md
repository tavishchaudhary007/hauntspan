# Tasks (waiting for approval; one at a time)

- [x] 1. P3 fix (4 Dec): a cancelled request (cut-in, barge-in, hang-up, switch) is not a failure; `LabCancelNotFailureTest` 6 pass.
- [~] 2. P1-a and P2-a timing and turn logs, P1-b diagnostic flag: built and installed 4 Dec. Waiting: one normal call and one
      diagnostic call where the user speaks.
- [x] 3. P1-b split (4 Dec): the wait is the connect (IPv6 route broken, 10 s per attempt), not the setup. Fix: IPv4-first
      interleaved order with IPv6 kept, both calls (user approved), connect timeout kept at 10 s. Early Gemini open dropped for now:
      with the connect fixed the setup is about 2.4 s. After-fix measurement waiting for calls (Wi-Fi and mobile data).
- [~] 4. P2: mic diagnostics corrected (peak since the last turn, dBFS); unprompted turns never cut in and are not rendered if still
      unprompted (no turn is blocked by the meter or by the transcription alone). Waiting for calls.
- [ ] 5. P4: lip-sync bases and think clips cached on the phone; upload timing per item.
- [~] 6. P5 (4 Dec): cause found (HealthSyncWorker is never scheduled); skip reasons logged; greetings and chips rendered in the
      existing session after a call ends or after a background preparation (no second session). Waiting for a phone check.
- [ ] 6b. First sentence 30 s against about 12 s later: stage-by-stage comparison from `modal app logs` captured during a call.
- [ ] 7. P7: second future after the first is callable (lab and phone).
- [ ] 8. P8: `/selfcheck name=voice` samples A-D, fp16 and fp32; recording-quality checks (layout shown first).
- [ ] 9. Avatar features on the phone (only after the privacy approval).
- [ ] 10. P6 snapshots (spec modal-lab-snapshots), then idle-window comparison.
- [ ] 11. Tasks 19 and 21 with the phone, Colab and Modal.

## Round 5 (waiting for approval; one at a time)
- [x] 12. (4 Dec, 3 tests, not deployed; also `GET /timings`) Lab: per-stage queue-wait and inference timing in `[speak]` lines; lab RAM and VRAM in `/health`.
- [ ] 13. Phone: log session id, status errors and recovery decision when the lab does not answer; ask for the existing session before any build.
- [ ] 14. Phone: stop chip pre-rendering after ready and after calls; store the answer of a tapped uncached chip.
- [ ] 15. Phone and lab: greeting rendered in preparation for the selected future, validated before ready, fallback on failure, Gemini told it was delivered.
- [ ] 16. Measure: first reply with chips off, with and without LAB_WARMUP=1; decide on warm-up from the numbers.
- [ ] 17. BUILD_LOG entries and the cost report (GPU seconds, Modal cost).
