# Lab call phone cache: tasks

Plan approved 2 Dec with: fillers as raw takes only; no idle prep or matte; fallbacks kept, with a log line.

Lab
- [x] 1. archive.py (allowlist, traversal, sizes, allow_pickle=False) + tests
- [x] 2. voice_conds.py (safetensors) + round trip test
- [x] 3. server.py: 15 min idle sessions, /session/open, /session/bucket, /session/close, /build, /health versions;
      consent as a record; fallback log lines; CPU ageing overlap + tests
- [x] 4. Worker: the new routes (full worker.js for pasting)

App
- [x] 5. LabCache.kt + tests (bucket, hit skips /build, miss triggers /build, LRU 6, version rebuild, delete wipes, no
      nearer bucket, safe names, byte-identical store and load)
- [x] 6. LabClient: versions, open, bucket upload (retried alone), build, close
- [x] 7. LabController: cache-first start, build and wait; Record again and Delete wipe the cache
- [x] 8. LabCacheWorker after the daily sync
- [x] 9. Timing logs; APK, lab tests, zip; secret scan and commit

On the GPU
- [ ] 10. Time to first sentence and average per line with and without the cache; per-bucket sizes and upload times

Later
- [ ] 11. Cache the question-chip answers' raw takes per bucket
- [ ] 12. Close the lab session when the call ends (today it ends 15 min after the last request, so a second call
      right after starts at once)

Update 3 Dec (PC-9), one task at a time, each logged in docs/BUILD_LOG.md
- [x] 13. Gate: add shared `FutureAges.today(...)`, use it in `FutureSelfViewModel.prepare()` and the worker; test that both
      get the same ages from the same inputs; the worker skips fillers when it returns null
- [x] 14. Lab: render fillers in /build, accept `filler_clip_<name>.mp4` at /session/bucket, return clips, [cache] timing lines, `filler_clip` version + tests
- [x] 15. App cache: voiced keys (exact age), nod key (future + bucket), plan, store, delete older days, cap, Delete wipes + tests
- [x] 16. App sync: upload cached clips; store built clips; per-bucket timing logs + tests
- [x] 17. Worker: build fillers with today's age; call setup timing logs
- [x] 18. APK, lab zip, targeted tests, secret scan, BUILD_LOG, commit on future-self-v2-requiem-memory
- [ ] 19. On the GPU: measure bucket sizes, download/upload/build times, filler render time, setup time with and without clips
