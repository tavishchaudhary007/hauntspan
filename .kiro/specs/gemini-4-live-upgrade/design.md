# Gemini 4 Live upgrade: design

## Findings (checked 2 Dec from this PC, no phone)

| Check | Result |
|---|---|
| `gemini-4-live` exists | Yes: direct socket, and a token pinned to it over the constrained socket the phone uses |
| Voice `Gacrux` on 4 | Works (plain, and with the app's full setup: tools, transcription, resumption, compression) |
| A wrong voice name | Socket closes with code 1007 "No matching speaker voice found" (this is the early close the fallback catches) |
| Who picks the model | The token (`fieldMask: "model,generationConfig"`). A phone setup asking for 3.8 on a 4-token still got the 4 voice |
| First audio after the question | 4: 0.48, 0.46, 0.53 s. 3.8: 0.66, 0.62, 0.57 s. About 15 to 25% faster in 3 runs each; Google's "over 3x" is not seen here (small sample, PC to Google, text question, not a phone call) |

## Worker (`worker/ghost_doctor/worker.js`)

- Constants (one place): `LIVE_MODEL = "models/gemini-4-live"`, `LIVE_FALLBACK_MODEL = "models/gemini-3.8-live"`,
  `LIVE_VOICE = "Gacrux"` unchanged.
- `handleLiveToken(apiKey, modality, fallback)`: the token's `bidiGenerateContentSetup.model` is `LIVE_FALLBACK_MODEL` when
  `fallback` is true, else `LIVE_MODEL`. The answer is `{token, expiresInSeconds, model}` with the model the token is locked
  to. The model is never read from the request (only the boolean `fallback`). No `thinkingConfig`.
- Line 625: `handleLiveToken(apiKey, modality, body.fallback === true)`; the header comment documents the `fallback` flag.
- Ghost Doctor (lines 23, 24) and everything else untouched.

## App

- `LiveConstants` (LiveSession.kt): `MODEL = "models/gemini-4-live"`, `FALLBACK_MODEL = "models/gemini-3.8-live"`.
- `LiveSession`: `setup()` takes the model to use (`MODEL` or `FALLBACK_MODEL`); the text and the system prompt are the same.
- `ModelFallback` (pure, new): `onEvent(setupDone, closed/failed)` -> `RETRY_ON_FALLBACK` exactly once, only when the
  primary has not completed setup; else `GIVE_UP` (today's behaviour). Holds `triedFallback`.
- `LiveSession` gets an optional `fallbackToken: (() -> String?)?`. On an early close or setup error with the primary model, and
  `ModelFallback` says retry: fetch a fallback token off the main thread, reconnect with `FALLBACK_MODEL`, re-send setup. If the
  token or the second session fails, the existing `end(FAILED / DROPPED)` path runs unchanged.
- `GhostDoctorClient.liveToken(..., fallback: Boolean = false)` adds `"fallback": true` to the body.
- The fallback call (`FutureSelfViewModel.openDevice`) and the real call (`LabController.startCall`) pass
  `fallbackToken = { client.liveToken(modality, fallback = true) }`.
- Logging: `LabLog.i("gemini", "model gemini-4-live")` and `"fallback to gemini-3.8-live: <stage>, <reason>"` for the real call
  (tag `LabCall`); the existing `logW`/`Log` path for the fallback call. Reasons are fixed words (`setup_error`, `socket_closed`,
  `unknown_model`), never a token, a key or server text beyond the close code.
- Comments that name 3.8 (`LabController`, `LiveSession`) now point at the constants. `FutureSelfTest.kt:269` reads
  `LiveConstants.MODEL` instead of the string.

## Not touched

`thinking_level`, prompts, UI, captions, the lab server, the cache, Ghost Doctor.

## Test plan

- `LiveSessionModelTest` (app): constants; one retry on a setup error, an early close and an unknown-model close; no retry
  after `setupComplete`; no second retry; a clean first connect never asks for a fallback token; the fallback token request
  carries `fallback = true`; no log line contains a token.
- Worker `test_worker.mjs`: token locked to 4; `fallback: true` locked to 3.8; a request cannot set the model; logs hold no
  token or key.
