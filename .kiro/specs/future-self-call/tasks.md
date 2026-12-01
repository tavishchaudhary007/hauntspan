# Future Self Call: tasks

| # | Task | Status |
|---|------|--------|
| 1 | Spec (requirements, design, tasks) and steering `.kiro/steering/future-self-call.md` | done |
| 2 | Assets: aging textures, `canonical_face_model.obj` + licence, Face Landmarker and hair models | done |
| 3 | Pure core: FaceMesh, FaceRegions, AgingMath, FutureAges, LipSync, MeshWarp, BlinkClock, FaceGuidance, OfflineLines | done |
| 4 | LiveSession dispatcher and prompts | done |
| 5 | Worker `live_token` action and tests | done |
| 6 | MediaPipe wrappers, photo store, consent flag | done |
| 7 | OpenGL ES 3 aging renderer | done |
| 8 | Mic, player with lip sync, offline TextToSpeech voice | done |
| 9 | OkHttp Live connector, ViewModel, screens (consent, capture, reveal, call, offline), entry button, route, previews | done |
| 10 | Tests: mesh, intensity, ages, envelope, warp, capture checks, offline lines, dispatcher; properties | done |
| 11 | Paste the new worker.js into Cloudflare, then live checks on the phone (manual list below) | todo |

Manual check list (FS-8.4): front camera in dim light; with glasses; with a beard; a full 5-minute
call (goodbye at 4:30); barge-in; airplane mode mid-call (one resume, then end); offline chips; a
demo screen recording at 30 fps; TalkBack on the call screen.

Built notes:
- 22 future-self tests, 23 tool tests, engine tests and 21 Worker tests pass. Debug APK 199 MB
  (MediaPipe models and native libraries add about 22 MB).
- Model `gemini-3.8-live` and the token shape are from Google's ephemeral token docs (30 Nov 2026).
  The token body uses `bidiGenerateContentSetup` + `fieldMask` from the API reference; check the first
  live token call.
- Voice `Gacrux` (described by Google as mature). Change `LIVE_VOICE` in worker.js and
  `LiveConstants.VOICE` together.
- The timeline switch is a 1.5 s morph of the same face, not a blend of two images.
- MediaPipe tasks-vision 0.10.26 (1.2.x not tried with this AGP).
