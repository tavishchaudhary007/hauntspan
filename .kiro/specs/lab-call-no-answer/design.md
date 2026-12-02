# Lab call never answers: design

## Lab (`lab-server/server.py`, `cache.py`)

- `SENTENCE_TIMEOUT_S` stays the single fallback value; `/health` adds `speak_fallback_s`.
- `SpeakRequest.request_id` (optional). Missing: the lab makes one.
- `Session` gains `speaks: dict[str, SpeakJob]` and `render_lock` (threading.Lock).
- `SpeakJob`: `id`, `cancel` (threading.Event), `lines` (append only), `done`, `cond` (Condition), `readers`.
- `POST /speak`:
  1. A known request id attaches a reader to the existing job (replays `lines`, then follows).
  2. A new one cancels the session's other running jobs, then starts the job's thread.
  3. The job thread takes `render_lock`, renders the sentences in order with the existing look-ahead, appends each
     NDJSON line, and ends with `{"done": true}` (or stops on cancel). The NDJSON lines are the same as today.
  4. The HTTP response is an async generator that follows the job's lines and checks `request.is_disconnected()`; when
     the last reader leaves before the job is done, the job's `cancel` is set.
- `POST /speak/cancel` (`session_id`, optional `request_id`): cancels that job, or all of the session's jobs.
- Cancellation points: `mark()` (called when each stage starts: tts, age_voice, motion, lipsync, composite) raises
  `SpeakCancelled` if the sentence's progress dict carries a set `cancel` event. `render_or_fallback` waits in 0.5 s
  slices so a cancel is seen at once, and does not run the voice-over fallback once cancelled. A cancelled sentence
  leaves no `say_*.mp4`.
- Logs: every `[speak]` line carries `<session6> <request id> <timeline>`. One summary line per request:
  `[speak] <tag> summary: tts a s, age_voice b s, motion c s, lipsync d s, composite e s, first clip f s, done|cancelled`.
- The prerender route is unchanged.

## App

- `SpeakDeadlines`: `first`/`next` come from `lab.speakFallbackMs() + 15 s` (`speak_fallback_s` from `/health`, read once per
  call setup, 90 s when absent). Tested as a pure function.
- `LabClient.speak(session, timeline, sentences, requestId, onLine)` keeps its contract; it returns a handle (or takes a
  `CallHolder`) so `LabController` can `cancel()` the OkHttp call. `LabClient.cancelSpeak(session, requestId)` posts
  `/speak/cancel` (best effort, short timeout, never throws).
- `LabController.answer()`:
  - one `speakJob` per call; starting a turn first cancels the previous one (call, then `/speak/cancel`);
  - a request id per turn (`<turn>-<random 4>`); a retry keeps the id and cancels first;
  - the retry loop sets the "weak line" notice only after it has checked the turn is still current, and clears the notice
    if the retry is dropped.
- `emptyScript()`: with an answer pending (a speak job running or clips queued) it only logs. With nothing pending it behaves
  as before.
- `LabLog`: `speak:` lines carry the request id; `gemini:` lines for setupComplete (seconds) and per turn (`turn n: chars,
  after speech yes/no, playing clip yes/no, result answered/empty/cancelled/dropped`).
- A small `SpeechEdges` helper records the time of the last mic speech edge (from the echo guard) so a turn can say
  whether it followed user speech.

## Tests

- Lab (pytest): a duplicate request id does not render twice; a new request cancels the older one; `/speak/cancel` stops
  the render between stages (a fake model that counts stage calls); the last reader leaving cancels; `/health` reports
  `speak_fallback_s`; `[speak]` lines carry the request id; the summary line.
- App: deadline = fallback + 15 s (and 90 s default); a new turn cancels the in-flight speak; a timeout cancels before
  the retry and keeps the request id; an empty turn does not drop a pending answer (and does when nothing is pending);
  the notice shows only when a retry starts and is cleared when it is dropped.
