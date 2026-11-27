# Ghost Doctor Q&A Chat — Tasks

| # | Task | Status |
|---|------|--------|
| 1 | Write spec: requirements, design, tasks | ✅ |
| 2 | Add `GHOST_CHAT_*` limits to `Evidence.kt` (design choice) | ✅ |
| 3 | Lambda: `ghost_chat.py` with system prompt, whitelist, history trim | ✅ |
| 4 | Lambda: route `action == "chat"` in `index.handler` | ✅ |
| 5 | App: `GhostChat.kt` (request builder, `ChatTurn`, rate limiter) | ✅ |
| 6 | App: `askGhostDoctor` + template replies in `GhostDoctorClient` | ✅ |
| 7 | App: `GhostChatViewModel` | ✅ |
| 8 | App: `GhostChatScreen` (chips, text box, typing indicator, theme) | ✅ |
| 9 | Nav: `ghost_chat` route + House screen button | ✅ |
| 10 | Unit tests: summary-only request, limits, fallback, rate limiter | ✅ |
| 11 | Run unit tests and fix failures (7 targeted tests pass) | ✅ |
| 12 | Build debug APK and check the screen on the phone (needs the user) | ⬜ |
