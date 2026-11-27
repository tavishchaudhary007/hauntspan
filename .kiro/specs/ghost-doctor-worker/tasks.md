# Ghost Doctor on a Cloudflare Worker: tasks

| # | Task | Status |
|---|------|--------|
| 1 | Spec (this folder) and plan approved | done |
| 2 | `worker/ghost_doctor/worker.js`: 1:1 port of narration and chat, POST only, 16 KB cap, token check, AbortController, reply caps, error-only logs | done |
| 3 | `worker/ghost_doctor/wrangler.toml` (Smart Placement ready, off) | done |
| 4 | Local test of worker.js with Node and a stubbed Gemini (token, size, shapes, fallback) | done |
| 5 | App: token into BuildConfig and the request header, https only, cleartext removed, `local.properties.example` | done |
| 6 | App: "The spirits lost signal. Your data never left your phone." on failures | done |
| 7 | Move the proxy to `tools/`; README "Deploy the ghost doctor" (dashboard and wrangler) and token caveat | done |
| 8 | gitleaks scan of the tree and full history; report findings | done |
| 9 | Deploy (user: Cloudflare sign-in), set the two secrets, curl tests: good token, bad token, oversized body | open (needs the user) |
| 10 | Phone test on mobile data with the PC off: narration, one chat question, airplane mode | open (needs the user) |
| 11 | BUILD_LOG entry | done |
