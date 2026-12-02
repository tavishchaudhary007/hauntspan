# Lab call never answers: tasks

One task at a time; each logged in docs/BUILD_LOG.md.

- [x] 1. Lab: shared fallback value in `/health`, request id, per-session job and lock, cancel on a new request, on disconnect
      and at `POST /speak/cancel` (checked between stages), `[speak]` lines with the request id and a summary line + pytest
- [x] 2. App: deadline = lab fallback + 15 s (pure function + `/health` read) + tests
- [x] 3. App: one speak per session (cancel the old, `/speak/cancel`), request id, cancel before retry, notice only on a real
      retry (cleared when dropped), empty turn does not drop a pending answer (LS-5 changed) + tests
- [x] 4. App logs: request id on `speak:` lines, Gemini setupComplete time, every turn (chars, after speech, clip playing,
      result)
- [x] 5. Check, no fix: how many of the six replies followed real user speech; can the mic hear the filler or the idle clip
      (from the code, then from the NA-5 logs of the next call)
- [ ] 6. Lab zip, APK, targeted tests, secret scan, BUILD_LOG, commit on future-self-v2-requiem-memory
- [ ] 7. On the GPU: one uncontended call; per-stage seconds and time to the first lip-synced frame in BUILD_LOG
