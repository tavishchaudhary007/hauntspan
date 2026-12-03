# Faster lab call replies: tasks

Order set by the user (highest gain first); stop wherever the user says. One task at a time, each logged in docs/BUILD_LOG.md with the
before and after table. A GPU task is verified by the user in Colab: after each task the BUILD_LOG gives the flag and the cell 7d
settings to run. The code and PC tests are mine.

- [x] 1. Baseline: `timing.py` (stage timer, context pool), `flags.py` and the lab's local `/flags` route, substage timers in voice,
      aged voice, LivePortrait, MuseTalk and composite, one `timing` line per request, `benchmark.py` and notebook cell 7d + pytest.
      GPU: run cell 7d once, nothing else changed, send the table. The detection share decides task 4.
- [x] 2. Warm-up line: one dummy line per process after the first session is ready; log its seconds. Flag: none (always on)
- [x] 3. LivePortrait source-feature reuse (`source_cache`), plus the per-bucket source face crop and bbox cache; pixel check
- [x] 4. Detection and parsing speedup (batched parsing and VAE encode, thread pool for detection; the GPU detector is only built if the baseline needs it) (`fast_prep`): batched parsing and VAE encode; if face detection is over 25 % of the line, a CPU
      thread pool first and a batched GPU detector only if that is not enough; box difference on one line
- [x] 5. Bigger batches: probed at warm-up, logged with the GPU name
- [x] 6. Chatterbox fp16 (`fp16`, Chatterbox only; off = today's output): named fp32 exceptions, fp32/fp16 clips side by side
- [x] 7. Shorter replies: the Future Self call prompt only
- [x] 8. Greeting cache: one greeting per future per day, rendered after the sync gate, Gemini told it already greeted; live greeting on a miss
- [x] 9. NVENC (`nvenc`): probe once at startup with a log line, libx264 fallback
- [x] 10. Overlap (`overlap`): only for the steps that really overlap; dropped if the measured gain is under 10 %
- [x] 11. Chip answers (Worker `/script`, at most 3 chips per future, rate limited per device, only when the lab is reachable, else
      skipped silently and the on-device lines used) and silent thinking clips (after the existing fillers, filler limit unchanged)
- [x] 12. Lab zip, APK, targeted tests, secret scan, final per-stage table in BUILD_LOG, commits in logical groups

Dropped: MuseTalk per-bucket latent reuse (frames differ per line; replaced by batching in task 4), TensorRT (SP-9), Modal (its own
spec, lab_modal; this code stays GPU-agnostic).

## Round 2 tasks (approved 3 Dec; measured on the Colab T4 4 Dec)

One task at a time. Each: measure before and after (3 runs, median, cold and warm apart), log in docs/BUILD_LOG.md, targeted tests, secret scan, commit on future-self-v2-requiem-memory.

- [x] 13. Prerender fault: `background_render` counts only real give-ways, waits against a 600 s deadline, logs the real reason. Test with a lock held 60 s.
- [x] 14. Avatar prep at setup (SP-10), flag `avatar_prep` (on). Built and tested on the PC; the added setup seconds on Colab and Modal are not measured yet (`[avatar] ... ready in N s`).
- [x] 15. VAE decode (SP-11): measured 4 Dec on the T4, no option faster (decode is the whole cost, the copy is 0.001 s). `vae_fast` stays OFF.
- [x] 16. Matte cache ON by default (4 Dec: -2.0 s per 106-frame line; the user checked the three side-by-side pictures and saw no difference at the mouth, jaw, hair, silhouette or edges). Uncached path kept as the fallback. GPU pack stays OFF: the 4 Dec visible-colour check found 1.48 % of the person's pixels over 8 levels (max 52).
- [x] 17. Frame queue ON by default (4 Dec: -0.5 s, 0.8 GB less VRAM, one lossy step fewer). Old video path kept as the fallback.
- [~] 18. Overlap: OFF by default (T4: -0.35 s, 2 %, under the 10 % rule). Flag and code kept. Modal (8 CPUs) to be measured with `/selfcheck name=pipeline session_id=latest`; turned on there (lab_modal ENV) only on a meaningful win at no cost or quality loss.
- [x] 18b. Batch 8 against 16 by the full-sentence baseline (4 Dec): batch 8 0.192 s a frame against 0.156 s for 16 (23 % slower). Batch 16 stays.
- [~] 19. Gemini's first-sentence gap: the log line is in (`timing: gemini gap ...`). Waiting for phone calls to read the median; SP-15 only if it is over 1 s.
- [ ] 20. 20 fps experiment (SP-16): not approved.
- [~] 21. Per-stage table and Modal price in BUILD_LOG (4 Dec). Left: the user's `modal deploy`, the Modal overlap check, and Modal billed seconds from its usage page.
