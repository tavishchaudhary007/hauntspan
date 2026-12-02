# Bug: lab call stuck on the filler

In the real (lab) call the person says only "Hmm... let me remember." and never answers; the call does not go on.

## Diagnosis (from the code; the phone and Colab were not connected)

One question, end to end, today:

1. Mic -> Gemini Live (token from the Worker) -> the reply text comes from Gemini's transcript of its own voice ->
   `onTurnComplete` -> `answer(text)`. Checked live from the PC on 2 Dec: the Worker gives a token in about 1 s and
   Gemini answers in about 1 s (spoken reply, transcript present).
2. `answer` -> `POST /speak` (session, timeline, sentences) -> one NDJSON line per sentence -> download -> player.
3. Colab: TTS -> aged voice -> motion -> MuseTalk -> composite, per sentence.

Causes found:

- **LS-2 Root cause: the call hears its own filler.** Since Real Call Fixes the lab call plays as media in normal audio
  mode, where the phone's echo canceller no longer has the speaker as its reference. The filler from the loudspeaker
  reaches the mic above the 0.03 speaking level. `onSpeaking(true)` while answering counts as a barge-in: `turn++` and
  `plan.cancel()`. Every clip of the real answer is then dropped as stale (`myTurn != turn`). When the filler stops, the
  quiet starts the filler again (`userStopped`). Gemini also hears the filler as the user talking and is interrupted.
  The loop never ends: only the filler is ever heard.
- No per-sentence deadline: `/speak` had one 150 s read timeout, the phone's own fallback fired at 20 s, and the
  real-call-realism pipeline takes 25 to 45 s per sentence.
- Silent failures: any exception in `/speak` on Colab broke the stream with no message, and the app swallowed every
  error (`runCatching`), including 404 (a session the lab forgot) and 401/403.
- An empty reply from Gemini left the turn waiting forever.

## LS-1 Trace

- App (Logcat tag `LabCall`, plus the last 20 lines in memory): token requested and received, reply length, the
  `/speak` request (URL, token set or missing, session prefix, timeline, sentence count and length), HTTP status and
  error body, each line (clip or {stage, error}), download size and time, handoff to the player, each filler, failures
  and the action taken. Times are from the start of the turn. No token, no user words.
- Colab (`lab_server.log`): per sentence each stage (tts, age_voice, motion, lipsync, composite) with its time, the
  full traceback of any exception, the total time. No text.

## LS-2 Echo guard (the fix)

- While a filler or an answer plays, and 400 ms after, the mic needs a loud (RMS 0.12), sustained (300 ms) voice to count
  as a barge-in, and Gemini gets silence instead of the speaker's echo. Otherwise as before.

## LS-3 Colab never fails silently

- A sentence that fails returns `{"index", "text", "url": null, "error": {"stage", "error"}}` and the stream goes on
  with the next sentence; the traceback goes to the server log. A sentence with no clip before the server timeout says so.

## LS-4 Timeouts and a forgotten session

- `/speak`: the first sentence may take 90 s, each later one 60 s (a watchdog cancels the call).
- 404 (unknown session): set up again from the saved recording (spec future-self-reuse-recording), then retry `/speak`
  once. No saved recording: go on-device.
- 401/403: go on-device (a retry cannot fix a token).

## LS-5 Safeguards

- The filler plays at most twice until an answer plays (once when the user stops, once more if still waiting); then
  the idle loop. Never a loop.
- On a failure: the caption "The line is weak. Trying again..." and one retry.
- If the retry fails: the lab path ends cleanly and the call goes on as the on-device call with the same question, with
  the small note "Lab unavailable, using on-device call".
- An empty script from Gemini is an error state: no lab call, the filler stops, "Future you didn't catch that. Ask
  again?".
- The old 20 s per-turn candlelight is replaced by this (it fired before the slower aged-voice clips could arrive).

## LS-6 Debug panel

- The app has no separate hidden developer setting; the debug-build items live in the call's three-dots menu. "Lab
  debug" there opens a panel with the last 20 LabCall lines and a "Test lab" button: /health, the saved session's
  status, one `/speak` ("Hello."), its download, each with a result and time.

## LS-7 Tests

- Timeout leads to the fallback; 404 leads to re-setup and one retry; an empty script leads to an error state; the
  filler never plays more than twice. Plus: deadlines, the echo guard, token masking, and the Colab stage error line.


## Change 3 Dec (spec lab-call-no-answer NA-3): LS-5 amended

An empty Gemini turn (0 characters) no longer cancels or drops a pending lab answer. It is logged and ignored while an answer
is pending (a lab request running or clips queued). With nothing pending it is still the error state ("didn't catch that").
