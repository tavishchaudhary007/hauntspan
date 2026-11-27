# Ghost Doctor on a Cloudflare Worker: design

## Today
- `lambda/ghost_doctor/index.py` (narration) and `ghost_chat.py` (chat) hold the prompts and rules.
  They were never deployed; `scripts/start_ghost_doctor_proxy.py` runs them on the PC, and the phone
  reaches it through `adb reverse tcp:8080`.
- The app reads `GHOST_DOCTOR_URL` from `local.properties`; the manifest allows cleartext traffic.
  OkHttp waits 10 s to connect and 35 s to read.

## Change
```
phone --HTTPS POST + X-App-Token--> ghost-doctor.<account>.workers.dev
        worker.js: POST? -> size <= 16 KB? -> token ok? -> narration | chat (ported) -> Gemini (AbortController)
```
- `worker.js`: an ES-module Worker (`export default { fetch }`). Ported 1:1 from the Python: the
  narration prompt builder, the chat SYSTEM_PROMPT, `sanitizeSummary`, `summaryBlock`,
  `buildContents`, the limits, the two-model fallback and the chat time budget. Only fetch, JSON and
  `crypto.subtle`/TextEncoder are used, so it pastes into the dashboard as is.
- Token compare: both strings hashed with SHA-256 and compared byte by byte, so length and content do
  not leak through timing.
- `wrangler.toml`: name `ghost-doctor`, `main = "worker.js"`, a compatibility date, observability logs
  on, and `[placement] mode = "smart"` left commented out until GDW-1.7 needs it.
- App: `BuildConfig.GHOST_DOCTOR_TOKEN`, the header on both calls, https-only check, cleartext removed,
  "lost signal" line on failures.
- The Python Lambda code stays as the reference for the port and for the local dev proxy in `tools/`.
  The Lambda template is not deployed.

## Why a Worker
No server to run, HTTPS by default, free tier covers this use (100,000 requests a day), and the code
can be pasted in the dashboard. Its trade-off: no built-in per-client rate limit on the free plan, so
the token and the body and reply caps are the abuse limits.
