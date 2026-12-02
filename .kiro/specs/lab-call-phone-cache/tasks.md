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
