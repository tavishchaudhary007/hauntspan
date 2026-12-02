# Gemini 4 Live upgrade: tasks

Plan approved 2 Dec.

- [x] 1. Worker: model constants, `fallback` flag, header comment, tests (`node test_worker.mjs`, 29 passed)
- [x] 2. App: `LiveConstants.MODEL` and `FALLBACK_MODEL`; `setup()` uses the session's model
- [x] 3. `ModelFallback` (pure) + `LiveSession` early-failure retry + `GhostDoctorClient.liveToken(fallback)`
- [x] 4. Wire both calls (fallback call, real call) and the logs (tag `LabCall` for the real call)
- [x] 5. Tests: `--tests "*LiveSession*"` (9 new) and FutureSelfTest (27); the model assertion reads the constant
- [x] 6. BUILD_LOG entry; the full `worker.js` for pasting; one `assembleDebug`
- [x] 7. Secret scan; one commit on `future-self-v2-requiem-memory` (not pushed)

On the device
- [ ] 8. Time to first audio on 4 vs 3.8 (the fallback call and the real call), how the voice sounds, both calls connect,
      and the fallback fires (for example by pasting a Worker with a wrong model name) and the call still works
