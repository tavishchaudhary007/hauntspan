# Ghost Doctor on a Cloudflare Worker: requirements

Goal: the Ghost Doctor works on the phone with no PC, no USB and no `adb reverse`. This replaces the
AWS Lambda plan (not built). Only the transport changes. The prompts, rules (summary JSON only, never
diagnose, "I can't tell from your data"), template fallback and chat behaviour stay exactly as they
are. Ghosts are unchanged.

## GDW-1 Worker
- GDW-1.1 One self-contained file, `worker/ghost_doctor/worker.js`, with no npm dependencies, so it can
  be pasted into the Cloudflare dashboard editor. `worker/ghost_doctor/wrangler.toml` deploys the same
  file with wrangler.
- GDW-1.2 It is a line-for-line port of `lambda/ghost_doctor/index.py` (narration) and `ghost_chat.py`
  (chat): same prompts, same summary sanitising, same limits, same models (gemini-3.5-flash, then
  gemini-flash-latest as backup), same request and response shapes. One route, as the app uses today:
  `POST` with a JSON body; narration is the default, chat is `{"action": "chat", ...}`. Replies are
  `{"message": "..."}`; errors are `{"error": "..."}` with the same status codes as the Python code
  (400 bad JSON or question, 502 chat unavailable, narration falls back to its template with 200).
- GDW-1.3 Secrets `GEMINI_API_KEY` and `APP_TOKEN` are read from `env` (set with
  `wrangler secret put` or in the dashboard). Never in code, the repo or the APK.
- GDW-1.4 `X-App-Token` must equal `APP_TOKEN` (constant-time compare), else 401. If `APP_TOKEN` is not
  set, every request gets 401. The README says this only slows casual abuse, because the token ships
  inside the APK.
- GDW-1.5 Limits: POST only (405 otherwise); body cap 16 KB (413); reply cap (narration 300 words as
  the prompt asks, chat 1,500 characters); each Gemini call is cut off with an AbortController
  (see open question Q1). Any failure returns the shapes above, never a stack trace.
- GDW-1.6 Logs: errors only (route and error type or Gemini status). Never request bodies, questions,
  replies or keys.
- GDW-1.7 If Gemini answers "User location is not supported" from the Cloudflare location serving the
  request, Smart Placement is turned on in `wrangler.toml` and the user is told.

## GDW-2 App
- GDW-2.1 `GHOST_DOCTOR_URL` (the Worker URL) and `GHOST_DOCTOR_TOKEN` come from `local.properties`
  into `BuildConfig`. `local.properties` stays git-ignored; `local.properties.example` lists the keys
  with placeholders.
- GDW-2.2 The app sends `X-App-Token` on both calls and accepts only `https://` URLs.
- GDW-2.3 No localhost, 127.0.0.1, 10.0.2.2 or adb-reverse addresses remain. `usesCleartextTraffic`
  is removed (it was only there for the PC proxy).
- GDW-2.4 The offline/error template reply stays. When the call fails or the phone is offline, the
  reply starts with "The spirits lost signal. Your data never left your phone." followed by the
  existing template (see open question Q2).

## GDW-3 Repo
- GDW-3.1 `scripts/start_ghost_doctor_proxy.py` moves to `tools/` as an optional local dev tool for
  trying prompts against the Python code, documented in the README.
- GDW-3.2 gitleaks scans the working tree and the full git history. Any Gemini key found is reported so
  the user can rotate it. History is not rewritten without the user's say.
- GDW-3.3 README section "Deploy the ghost doctor": dashboard paste steps and wrangler steps.

## GDW-4 Checks
- GDW-4.1 curl against the deployed Worker: good token (200), bad token (401), oversized body (413).
- GDW-4.2 Real phone on mobile data, PC off: narration, one chat question, airplane mode (template).
- GDW-4.3 Log the change in `docs/BUILD_LOG.md`.

## Open questions
- Q1 Timeout. Gemini took 17 to 28 s per answer when tested on 26 Nov. A 15 s cut-off will turn many
  answers into the template reply. Default unless told otherwise: 15 s as asked, measured with curl
  once deployed; if most answers time out, raise it to 25 s (the app waits 35 s).
- Q2 The line "The spirits lost signal..." is not in the app today (the chat fallback starts "The
  spirits are quiet right now, mortal..."). Default: add it as the first line of the error/offline
  replies, keeping the rest of each template.
