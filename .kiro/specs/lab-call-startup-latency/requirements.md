# Lab call: repeated-call startup and first-reply latency (investigation, 4 Dec)

User request 4 Dec: find the real causes before any new optimisation. Nothing here is built. Each finding says whether it is a
MEASUREMENT (phone log 4 Dec 01:21-01:34, Modal), a CODE OBSERVATION, or an ESTIMATE.

## Measured (phone log, Modal, 4 Dec)
| Step | Time | Kind |
|---|---|---|
| Modal cold start: first health timeout to "modal warm: ready" | about 3 min (01:21:23 to 01:24:22) | measured |
| Cloudflare 530 / 1016 on the first health check | 01:21:26 | measured (Modal URL not resolving while it started or redeployed) |
| Session reopened from the phone cache | 11 items reused, 0 to build; 5 filler clips reused, 3 rendered | measured |
| `/session/open` | 8.8 s | measured |
| Bucket upload as_is (1688 KB) / fixed (1127 KB) | 19.3 s / 2.2 s | measured |
| Lab build after the uploads | 111 s | measured |
| Session ready, total | 146 s | measured |
| Cached greeting | none ("Gemini opens live") | measured |
| Gemini Live `setupComplete` after the socket opened | 26.7 s (1st call), 27.1 s (2nd call) | measured |
| First reply, first sentence on the phone | 16.1 s | measured |
| Later replies, first sentence | 11.6, 21.1, 10.4, 13.3, 15.1, 13.0 s | measured |
| Second call, same session, same 69-character reply | 0.87 s (all 3 clips from the clip cache) | measured |

## Code observations and log observations
1. Hanging up keeps the lab session: the 2nd call (01:31:37) used the same session `-X24m8`, with no new upload or build. On Colab
   this is why repeated calls are fast.
2. On Modal the session lives only in the container's memory and `/tmp`. When the container scales down (10 min idle) it is gone.
   The next call reopens from the phone cache: face, idle loop, takes and voice_conds are reused, but the lab must rebuild what only
   ever lived in its memory: the lip-sync bases (34-42 s each on the T4), the first avatar (31 s), the matte cache, the think clips,
   and the voiced fillers whose exact looksAge changed. The log shows "removed 3 filler clips of another age": the looksAge had
   changed, so those 3 were rendered again (correct under the exact-looksAge rule).
3. Gemini Live takes about 27 s to answer `setupComplete` on both calls, after the call screen is up. That is the largest single
   wait on a repeated call. The token from the Worker took 0.4-0.5 s, so the time is inside Gemini's setup. Cause not found yet
   (candidates: the size of the system prompt with memory and summary, the model, the region). Needs a timed check.
4. No cached greeting was available, so the call waits for Gemini's first turn, then a full lab render.
5. Gemini produced turns 2-13 with "no mic speech yet": it kept talking without the user speaking (mic peaks 0.000-0.024). Each
   new turn cut in on the one being rendered, so GPU work was thrown away. This needs checking with the user: was anyone speaking?
6. BUG (code observation from the log): after a cut-in, the cancelled request (t5-dee2) was counted as a NETWORK failure, retried,
   cancelled again, and the call fell back to the on-device call (01:31:14 "lab unavailable"). A cancel for a cut-in must not count
   as a failure. Not fixed yet (waiting for approval, as asked).
7. Framing: "scale 1.65 -> 2.40, face centre 66 %, LOWERED_TO_HIDE_EDGE": on this body crop the face ends low and at the scale cap.
8. The first reply is slower than later ones mostly because it pays for Gemini's setup and the empty cached greeting. In this log it
   did not wait behind background work (no prerender lines). The lab-side split (GPU queue, voice, MuseTalk, VAE, encode) needs the
   `[speak] ... timing` lines from `modal app logs hauntspan-lab`, which were not read yet.

## What could be restored instead of rebuilt (estimates unless stated)
| Item | Where it lives now | Restore from the phone | Rebuild on the GPU |
|---|---|---|---|
| Face, idle loop, filler takes, voice_conds | phone cache | yes (done today, measured 8.8 s + 21.5 s of upload) | not needed |
| Voiced filler clips at the exact looksAge | phone cache | yes when the age is unchanged | 3 rendered in the log (age changed) |
| Lip-sync bases (raw 8 s loop per future) | lab memory and /tmp only | could be cached on the phone (an mp4, about 1-3 MB each, estimate) | 34-42 s each (measured on the T4) |
| Avatar features (detect, parse, VAE latents) | lab GPU memory only | possible as a file, but it is face-derived data; needs the user's privacy decision | 31 s first future, 20 s second (T4, measured) |
| Matte cache | lab memory | not worth it (rebuilt during the first line) | part of the first line |
| Think clips | lab /tmp | yes (silent, small) | seconds |
No face or voice data goes to a new cloud store or Volume without the user's separate approval.

## Before and after plan (not approved, nothing built)
| Problem | Now (measured) | Proposed change | Expected (estimate) |
|---|---|---|---|
| Gemini setup | 27 s every call | Open the Gemini socket while the lab session is being restored, not after; find why setup takes 27 s | up to -27 s on a repeated call |
| Cut-in counted as failure | lab call lost | Treat a cut-in cancel as not a failure | no fallback |
| Lab rebuild after scale-down | 111 s build | Cache lip-sync bases and think clips on the phone like the idle loop | about -80 s (2 bases) |
| Avatar after scale-down | 31 s | Needs a privacy decision (face-derived features on the phone) | -31 s |
| Cold start | about 3 min | Memory snapshots (separate plan, spec modal-lab-snapshots) | to be measured |
| No cached greeting | full render | Check why none was cached that day | first reply plays at once |
| Gemini talking with no user speech | GPU wasted on cut-ins | Check the mic and the prompt; do not answer non-speech | fewer renders |

## Approval conditions (user, 4 Dec)
- Order: 1 cancel bug, 2 Gemini 27 s, 3 unsolicited replies, 4 greeting, 5 restore assets, 6 snapshots, 7 background preparation and
  capsule, 8 second future, 9 voice clarity, 10 tasks 19 and 21 (adjusted only to avoid two tasks editing the same files).
- Gemini: the short prompt without tools is a diagnostic only; tools, memory, persona and safety instructions stay. Early Gemini
  start only after the user asked for a call.
- Unsolicited replies: never drop a turn only because our meter or the transcription saw no words; a real question must be answered.
  The opening greeting and suggested-question chips stay. Stop unintended turns from starting GPU renders.
- Restore: lip-sync loops and think clips on the phone are approved. Avatar features: show the exact data, format, size, retention
  and security design first. No cloud storage of personal features. 400 MB cap, exact looksAge, model versions, full deletion. Restore
  only when faster and cheaper than rebuilding. Split the 19 s upload into network, Worker relay, server work and waiting; no
  recording-quality loss.
- Greeting: find why the background job did not run; reuse a valid greeting at once; a missing one is made in spare preparation time,
  never delaying readiness; its GPU time counted in the cost report.
- Snapshots: a separate test deployment, models only, normal loading kept, measured before production; idle window stays 10 min.
- Voice: samples A-D plus fp16 and fp32; nothing changes until the user has listened. Voice identity and exact looksAge kept.

## Round 5 (4 Dec, user decisions, plan shown, waiting for approval)

- **GR-1 Greeting during preparation.** The selected future's opening greeting (one or two short sentences) is rendered during candle
  preparation (foreground and background), downloaded and validated before "ready" is announced. A valid cached greeting (exact
  looksAge, text hash, versions) is reused and never rendered again. Played at once after the call connects. If it fails or times
  out, preparation still ends ready and the existing fallback (Gemini opens live) is used. Gemini is told the greeting was already
  delivered (its text as a model turn) so it does not greet again.
- **GR-2 Greeting as warm-up.** Measure whether the greeting render warms voice, aged voice, lip sync and composite as the old "Hm."
  line did; if it does, the warm-up line is not added (LAB_WARMUP stays off), so no duplicate GPU work.
- **CH-1 Chips on demand.** Keep the suggested questions and UI. Reuse any valid cached chip answer. An uncached chip is rendered when
  tapped, then cached for later. No pre-rendering of chips after preparation or after calls. No wake of Modal only for chips.
- **LP-1 Live replies first.** No optional render starts while a reply is queued or running; optional work pauses between GPU
  stages; the /speak pile-up and cancellation fixes stay. Queue wait is logged apart from inference time.
- **FR-1 First reply 29.4 s vs 11.5 s.** Find the cause by measurement (practice line, greeting and chip contention, second future,
  cold kernels, avatar and matte cache, voice conditioning, queue wait). Not assumed to be fixed by the greeting cache.
- **SL-1 Lab session lost.** Find why the lab did not answer after the call and the session was "none yet". Check GPU and system
  memory, crashes, restarts, expiry, network timeouts, background concurrency. A failed status request never starts a build; first
  establish whether the existing session is recoverable.
- **VR-1 Verification.** Measure extra candle time, GPU time saved by dropping chip pre-rendering, first-reply latency and Modal cost.
  Models, 25 FPS, resolution, quality, privacy and resources unchanged.
