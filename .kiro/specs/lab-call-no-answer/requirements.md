# Lab call never answers (bugfix, builds on lab-call-stuck-filler and lab-call-phone-cache)

Found in the logs of the 3 Dec test (phone `LabCall` log and the Colab `[speak]` log). Six `/speak` requests in 2 min 54 s, none
played. Reasons, all verified in the logs or the code:

1. The app gave up at 90.0 s on the first sentence; the lab's own voice-over-idle fallback fires at 90 s and the clip was
   ready 6 to 8 s later (`ready in 96.9 s`, `96.3 s`, `97.9 s`). The answer always arrived after the app had given up.
2. Requests piled up on one GPU queue. LivePortrait itself took 6 to 16 s, but the motion stage took 42 to 44 s because it
   waited behind other requests. The lab never drops abandoned work.
3. Nothing plays after the two fillers, so the user asks again and more turns start.
4. An empty Gemini turn bumped the turn counter and dropped a pending answer (01:49:09.7 dropped the 01:49:07.2 request).
5. "The line is weak. Trying again..." stayed on screen while no retry ran (a retry of an old turn is dropped silently when
   a newer turn exists).

## NA-1 One speak at a time per session, cancel the old one

- The phone sends at most one `/speak` per session at a time. A new turn cancels the one in flight (it closes the
  stream, calls cancel on the connection, and tells the lab with `POST /speak/cancel`). Only the newest turn is spoken.
- The lab keeps one render at a time per session (a lock). A new request for a session cancels that session's older
  request. A request that repeats a request id returns the existing job (its lines so far, then the rest), not a new render.
- The lab stops rendering when the phone disconnects, or on `POST /speak/cancel`, and checks between stages (TTS, aged
  voice, LivePortrait, MuseTalk, composite). A stage that is already running finishes; the next one does not start.
- Cancelled work is not cached and not handed to a later request.

## NA-2 Deadline from one shared value

- The lab's fallback time (`SENTENCE_TIMEOUT_S`, 90 s) is the only value. `/health` reports it as `speak_fallback_s`.
- The app's wait for a sentence is `speak_fallback_s + 15 s` (first sentence and each later one, because the lab's
  fallback applies to every sentence). The app never gives up before the lab answers. If `/health` gives no value, the
  app assumes 90 s. The lab's 90 s fallback itself stays.

## NA-3 Empty turn (changes LS-5)

- A Gemini turn with 0 characters must not cancel or drop a pending lab answer. It is logged, and nothing else happens
  while an answer is pending. With nothing pending it behaves as before (the "didn't catch that" state).

## NA-4 Notice

- "The line is weak. Trying again..." shows only when a retry really starts (a new `/speak` for the same turn).
  When the retry is dropped (a newer turn exists), the notice is cleared.
- A retry cancels the old request first and keeps the same request id.

## NA-5 Logs

- Phone (`LabCall`) and lab (`[speak]`): a request id on every `/speak` line. Never a token or the sentence text.
- Phone: the time Gemini's `setupComplete` arrived (seconds since the session started), and for every Gemini turn: its
  characters, whether it followed user speech (a mic speech edge in the last 20 s), whether a lab clip or filler was
  playing at the time, and whether the turn was cancelled or dropped.
- Lab: one summary line per request: seconds per stage (TTS, aged voice, motion, lip-sync, composite), time to the first
  lip-synced clip, and `done` or `cancelled`.

## NA-6 Check, no fix: does the mic pick up the phone's own sound?

- Report how many of the six replies followed real user speech, and whether the filler or the idle clip can reach Gemini
  through the mic. The existing logs cannot answer it (no speech edges were logged); NA-5 adds the data. No change to the
  echo guard in this task.

## NA-7 Measure one uncontended call

- After NA-1 to NA-4, one call with a single question, nothing else running: per-stage seconds and the time to the first
  lip-synced frame, from the NA-5 lab summary line. Logged in docs/BUILD_LOG.md. Needs Colab and the phone.

## Not changed

The `/speak` NDJSON contract (a request id is an optional extra request field), word-timed motion, the aged voice, the
filler limit (2), the lab's 90 s voice-over-idle fallback, the on-device fallback, the call UI, other screens and Ghost
Doctor. There is no Modal path in this repo (the lab is the one Colab server behind the Worker's `/lab` route), so there is
nothing separate to change for it; if one is added it must use the same `/speak` rules.
