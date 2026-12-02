# Gemini 4 Live upgrade

Switch the Live model of both Future Self calls (the on-device fallback call and the real lab call, whose brain is the
same Live session) from `gemini-3.8-live` to `gemini-4-live` (released 2 Dec 2026, free tier, same token price).

## GL-1 What changes

- The Worker's Live token (`worker/ghost_doctor/worker.js`) is made for `gemini-4-live`.
- The app's `LiveSession.kt` sets up its session for `gemini-4-live`.
- The model name is one constant on each side (Worker: `LIVE_MODEL`; app: `LiveConstants.MODEL`), and the retry model is one
  constant on each side too. No model string anywhere else (comments and tests read the constants).

## GL-2 Fallback: one retry on gemini-3.8-live

- If the `gemini-4-live` session fails before setup completes (setup error, unknown model, unsupported voice, or the socket
  closing early), the call retries once with `gemini-3.8-live`.
- If that fails too, the existing behaviour stays (FAILED / dropped, the existing notices and the on-device or recovery
  paths).
- The token pins the model (`fieldMask: "model,generationConfig"`): the phone cannot choose a model by itself. The retry
  therefore asks the Worker for a token made for the fallback model.
- A session that fails after setup completed is not a model problem and does not retry on 3.8 (the existing resume rules
  apply).

## GL-3 Rules

- `thinking_level` is not set (unset is the fast mode).
- The voice name must exist for `gemini-4-live`. Checked 2 Dec: `Gacrux` works on both models (a wrong voice name closes the
  socket with code 1007, "No matching speaker voice found"), so the voice stays.
- Logging: the model used, and why a fallback fired (the stage and a short reason), under tag `LabCall` for the real call and
  the existing logging for the fallback call. Never a token or a key.

## GL-4 Not changed

- Ghost Doctor chat and summaries: `gemini-3.5-flash`, then `gemini-flash-latest` (worker lines 23 and 24), all prompts,
  rules and the template fallback.
- System prompts, the call UI, captions, other screens, the lab server, the phone cache.

## GL-5 Tests

- The app's model constant is `gemini-4-live`; the retry constant is `gemini-3.8-live`.
- A setup failure triggers exactly one retry with `gemini-3.8-live`; a second failure ends as today; a failure after setup
  does not retry on 3.8; a call that works first time never touches the retry.
- Worker: the token is locked to `gemini-4-live`; `fallback: true` gives a token locked to `gemini-3.8-live`; the model is
  never taken from the request; the token never appears in logs.
- Run: `.\gradlew.bat :app:testDebugUnitTest --tests "*LiveSession*" -q`, and the Worker's `node test_worker.mjs`.

## GL-6 Delivery

- The full `worker.js` for pasting into the Cloudflare dashboard.
- A BUILD_LOG entry: what changed, files, test results, and what still needs a device check.
- A secret scan, then one separate commit on `future-self-v2-requiem-memory`. Never pushed to main.
