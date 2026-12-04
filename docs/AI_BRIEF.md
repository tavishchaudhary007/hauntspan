# Hauntspan: brief for an AI assistant

Paste this at the start of a chat so the assistant knows the app and how the owner works.

## 1. What the app is

Hauntspan is an Android app (Kotlin, Jetpack Compose) built for Kiroween 2026. It reads Galaxy Watch health data
through Samsung Health on the phone and turns it into an "equivalent age" (how old the body acts). The look is a
haunted house: carved pumpkins, ghosts, a ghost doctor. It is not medical advice.

- Repo: `C:\Users\Raj Kumar\Desktop\watch` (Windows, PowerShell). Work branch: `future-self-v2-requiem-memory`.
- Android: minSdk 29, Java 17, Room cache, WorkManager sync. Samsung Health Data SDK 1.1.0 (read only, in `app/libs`).
- The method follows `docs/SPEC.pdf` (Section 8 overrides earlier sections). Nine habits are compared with health
  targets; each adds or removes years; the result is a median and a range from a Monte Carlo run. All numbers and
  citations are in `Evidence.kt`.
- Demo mode loads bundled sample data (older days are synthetic) so the app works without a watch.

## 2. Modules

| Module | What it is |
|---|---|
| `app` | The phone app (all screens below) |
| `shared` | Code shared with the watch (scoring, night mapping) |
| `wear` | Wear OS app, Tile, complication |
| `watchface` | Watch Face Format face (no code). Only the age flickers, never the whole image |
| `benchmark` | Macrobenchmark and Baseline Profile (needs a phone) |
| `worker/ghost_doctor/worker.js` | Cloudflare Worker: Gemini calls, Live tokens, Lyria music relay, `/lab` relay |
| `lab-server/` | The GPU "lab" for the realistic Future Self call (FastAPI), run on Colab or Modal |
| `lab_modal/app.py` | Modal app `hauntspan-lab`: the same lab server on an L4, weights in a Volume, `/warm`, 10 min idle |
| `scripts/`, `art/` | Blender bake scripts and art for the pumpkin stage |

## 3. Screens

- **Home**: the age on a ray-traced carved pumpkin (Blender bake, blended at runtime), dust and ghosts on top.
- **Trends**: equivalent-age chart, pace dial, haunted cards, the Stitched Monster collage, the Heartbeat Requiem card.
- **Breakdown**: per-habit potion bars and metric detail pages.
- **About**: settings (demo mode, haptics, data source), Ghost Doctor settings ("Doctor remembers me", "Burn the
  records"), "Calculated in the lab", credits, data notes, the AI disclosure lines.
- **Ghost Doctor chat**: Gemini through the Worker; only summary numbers leave the phone. Rules: summary JSON only,
  never diagnose, "I can't tell from your data". Chat memory in Room. The `tools` route gives Gemini 7 phone-side tools
  on the age engine (max 5 calls per message). The real age comes from the age setting, the same as the pumpkin. No "i"
  buttons in the chat any more. Offline replies are marked "From the lab (offline)".
- **Bedroom Ghosts**: AR (SceneView 2.2.1) or flat scene. **Health Connect** is a second data source after Samsung.
- **Heartbeat Requiem**: a 90 s piece of music made from the latest recorded night (Lyria through the Worker, offline
  organ fallback), a phonograph screen, a music-player bar, MediaSession, video export with WorkManager.
- **Heart in a Jar** (pulse screen).
- **Future Self**: a capture screen, a reveal ("This is you at 70"), then a video call with your future self:
  - **Fallback call** (on-device): your photo aged on the phone with a GL shader, voice from Gemini Live (audio).
  - **Real (lab) call**: a one-time setup (consent line, script video, photo) sent to the lab, which ages the face (SAM),
    clones the voice (Chatterbox), animates it (LivePortrait), lip-syncs (MuseTalk) and returns packed-alpha MP4 clips.
    The app plays them over a painted porch backdrop with a seated pumpkin. Gemini Live (text from its transcript) is the
    brain.
  - Two futures: A (keep habits) and B (change habits). Switch labels: Stay/Change when the equivalent age is above the
    real age, Keep/Slip for fit users.
  - WhatsApp-style call UI: hang-up, mic, camera, speaker, three-dots menu (questions pill, options card), your video in a
    corner, PiP, captions off by default (word-timed live captions when on), a pumpkin with the looks age.
  - End card: "The line goes quiet."

## 4a. Lab on Modal (current main path)

- `Call (Modal)` button. The Worker's `/lab-modal` route forwards to `MODAL_LAB_URL` with `MODAL_LAB_TOKEN` (Worker
  secrets). Deploy with `modal deploy lab_modal/app.py`; logs with `modal app logs hauntspan-lab`. Keep the 10 min idle
  window until cold-start costs are measured. No extra GPU, CPU or RAM, no keep-alive.
- A cold Modal wake takes 1 to 3 min. Preparation is a WorkManager job with a notification and an in-app ready capsule;
  it waits for the wake (`/warm`, up to 5 min) before uploading.
- The phone caches the recording, idle loop, voice and fillers (400 MB cap, exact looksAge and model versions) and
  restores a lost session from them. The opening greeting is cached per exact looksAge.
- Lab `GET /timings` gives the last 60 `/speak` timing reports (GPU wait apart from run time); `/health` shows free
  RAM, VRAM and the GPU queue.
- Reliability fixes (4 Dec): a deliberate cancel or cut-in is never a network failure; Gemini Live connects IPv4 first
  (IPv6 kept), which cut the start from 33 to 63 s to under 1 s; a Gemini turn with no input never cuts in.
- Open work is in `.kiro/specs/lab-call-startup-latency/` and `.kiro/specs/modal-lab-snapshots/`.

## 4b. The lab on Colab

- `lab-server/lab_server.ipynb` on a T4 GPU. Steps: 1 settings (`AGE_VOICE`, `IDLE_LIFE`), 2 code (upload
  `lab-server.zip` made by `python make_zip.py`), 3 Python 3.11 env, 4 weights (downloaded, never committed), 5 start
  server, 6 cloudflared quick tunnel (put the URL in the Worker secret `LAB_URL`), 7 keep-alive, 7b A/B voice, 7c checks,
  8 shutdown.
- To replace old code in Colab: a cell with `!rm -rf /content/hauntspan`, then step 2 again.
- The phone never talks to the lab directly: always through the Worker's `/lab` routes. Sessions are wiped after 2 h.
- Pipeline per sentence: TTS -> aged voice (parselmouth) -> per-line LivePortrait motion -> MuseTalk -> composite (packed
  alpha 1440 x 1280) -> NDJSON line per sentence from `POST /speak`. Each stage is logged; a failure returns
  `{stage, error}`.
- The phone keeps the recording (consent, script video, photo) in app-private storage and reuses it.

## 5. Secrets and safety (must keep)

- Keys live only in Worker secrets (`GEMINI_API_KEY`, `APP_TOKEN`, `LAB_URL`, `LAB_TOKEN`, `MODAL_LAB_URL`,
  `MODAL_LAB_TOKEN`), Colab or Modal secrets, or the git-ignored `local.properties` (`GHOST_DOCTOR_URL`,
  `GHOST_DOCTOR_TOKEN`). Never in code, logs or the repo. The app token does ship inside the phone APK, so a public APK
  exposes it.
- A Gemini `429` means the key is out of quota. Ghost Doctor and Future Self share `GEMINI_API_KEY`.
- Lab: an under-18 face is refused; consent line recorded; "Delete my face and voice" wipes the lab session and the phone
  copies. Disclosure: "Future Self voice is your own voice, cloned and aged with AI."
- Model weights are never committed.

## 6. Build, test, install

```
cd "C:\Users\Raj Kumar\Desktop\watch"
.\gradlew.bat :app:assembleDebug -q
.\gradlew.bat :app:testDebugUnitTest --tests "*SomeTest" -q     # targeted; results in app\build\test-results\testDebugUnitTest\*.xml
adb install -r app\build\outputs\apk\debug\app-debug.apk         # adb from sdk.dir in local.properties, platform-tools
adb logcat -s LabCall                                           # the lab call trace
```

Lab tests: in `lab-server`, `python -m pytest -q tests`. The build machine is often low on memory: run one build at a
time and targeted tests.

## 7. How the owner works (follow these)

- **Plan first** for new features; ask when anything is unclear. For layout-shift (CLS) changes, agree first where the
  changes go.
- **Spec first**: each feature has `.kiro/specs/<name>/requirements.md`, `design.md`, `tasks.md`. Update the spec before
  coding.
- **Log every change** in `docs/BUILD_LOG.md`.
- **Scope**: change only what was asked. Do not touch other screens unless told.
- **Git**: commit only on the feature branch, in logical groups, after a secret scan. Never push to main.
- When asked for "the exact first version" of a look, restore every parameter of that version.
- Ghost doctor: keep prompts, rules and template fallback as they are; only the transport may change.
- The Worker is edited by pasting `worker/ghost_doctor/worker.js` into the Cloudflare dashboard: give the full file.
- Long multi-line PowerShell scripts can be blocked by a safety rule: make edits with a file tool in small pieces.
- Plain, short answers; say what was verified and what was not (phone or Colab not connected).

## 8. Where things are

| Need | Path |
|---|---|
| Future Self screens and call | `app/src/main/java/com/watchage/ui/futureself/` (`FutureSelfScreens.kt`, `FutureSelfViewModel.kt`, `LabScreens.kt`, `LabController.kt`, `CallOverlay.kt`, `CallScene.kt`) |
| Future Self logic | `app/src/main/java/com/watchage/futureself/` (`lab/`, `gl/`, `audio/`, `CallFraming.kt`, `RealCallLook.kt`) |
| Requiem | `app/src/main/java/com/watchage/requiem/` and `ui/trends/requiem/` |
| Worker | `worker/ghost_doctor/worker.js` |
| Lab server | `lab-server/` (`server.py`, `models_real.py`, `aged_voice.py`, `life.py`, `motion.py`, `lipsync.py`, `composite.py`) |
| Specs | `.kiro/specs/` |
| Change history | `docs/BUILD_LOG.md` |
