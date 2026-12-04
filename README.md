# Hauntspan

**Meet the ghost of your future self.**

 - **Demo video:** https://youtu.be/bhbZAdUFZU8
- **Download:** [Hauntspan for Kiroween 2026](https://github.com/tavishchaudhary007/hauntspan/releases/tag/v1.0-kiroween): phone, Wear OS and watch face APKs. Demo Mode works without a watch.

<p>
  <img src="docs/screenshots/home.png" alt="Home: the age on a carved pumpkin" width="200">
  <img src="docs/screenshots/room.png" alt="A habit room" width="200">
  <img src="docs/screenshots/ghost-doctor.png" alt="Ghost Doctor chat" width="200">
  <img src="docs/screenshots/future-self-call.png" alt="Future Self video call" width="200">
</p>

## Features

- **Equivalent Age:** nine habits from your watch become one age, with a likely range and a pace of ageing.
- **The nine rooms:** each habit is a room of the haunted house, showing how many years it adds or takes away.
- **Dorian Gray Portrait:** a portrait of you that rots or heals with your age.
- **Ghost Doctor:** a chat that answers from your own numbers, using tools that run on the phone. It never diagnoses.
- **Frankenstein Anatomy:** the Stitched Monster on Trends. Tap a body part to see the habit behind it.
- **Heart in a Jar:** measure your pulse with the phone's camera, no watch needed.
- **Heartbeat Requiem:** 90 seconds of music made from the heart rate of your latest recorded night.
- **AR Ghosts:** point the camera at your bed and a ghost rises for each restless night.
- **Future Self call:** a video call with yourself at an older age, in two futures: keep your habits or change them.
- **Wear OS:** a watch app, a Tile, a complication and a watch face, all showing the pumpkin age.

**Health data:** read from the Samsung Health Data SDK, with Health Connect as a second source.

## Built with Kiro

- `.kiro/specs/`: 40 specs. Each feature started as requirements, a design and tasks.
- `.kiro/steering/`: 5 files for the product, tech rules, layout and two safety contracts (Ghost Doctor, Future Self).
- `.kiro/hooks/on-save.json`: runs the module's Kotlin unit tests whenever Kiro saves a Kotlin file.
- `.kiro/agents/`: two read-only review agents. Details in [KIRO_USAGE.md](KIRO_USAGE.md).

Two examples from `docs/BUILD_LOG.md`:

- **Lab call phone cache:** the `lab-call-phone-cache` spec set the rules first: reuse an item only if its model version and hash match, cap the cache at 400 MB, and wipe it on delete. The code followed in seven tasks.
- **Call startup:** the `lab-call-startup-latency` spec required measuring before fixing. The phone log showed the Gemini socket took 33 to 63 s, waiting on broken IPv6. After the IPv4-first fix it opened in 0.52 s and 0.21 s on the phone.

## About

An Android app that reads Galaxy Watch health data through Samsung Health on the phone and turns it into an equivalent age. The age is shown as a haunted house with a ghost doctor.

Built for Kiroween 2026 (Frankenstein category). The method follows `docs/SPEC.pdf` (Section 8 overrides earlier sections). Specs, steering and hooks are in `.kiro/`.

## What it is

- Kotlin and Jetpack Compose, minSdk 29, Java 17. Room for the cache, WorkManager for sync.
- Samsung Health Data SDK 1.1.0 (the `.aar` is in `app/libs`), read only, developer mode. Health Connect is a second source; Samsung Health is tried first, and About shows which one is in use.
- Nine habits are compared with health targets. Each adds or removes years. The result is a median and a likely range from a Monte Carlo run. All numbers live in `Evidence.kt` with their citations.
- The ghost doctor narrates a weekly summary and answers questions. Only summary numbers leave the phone. It runs on a Cloudflare Worker (`worker/ghost_doctor/worker.js`); the Gemini key is a Worker secret, never in the app or the repo.

## Screens

- **Home**: the age on a ray-traced carved pumpkin, with dust and ghosts. Bad nights make the light inside flicker.
- **Trends**: the age chart, pace dial, the Stitched Monster (tap a body part to see its habit) and the Heartbeat Requiem card.
- **Breakdown**: one bar per habit and a detail page for each metric.
- **Ghost Doctor**: a chat with Gemini function calling. Seven tools run on the phone against the age engine (current age, what-if, compare weeks, best next step, body parts, habit history, last night), at most 5 per message. It remembers past visits in Room unless you turn that off in About. When the Worker cannot be reached it answers from the engine alone, marked "From the lab (offline)". About explains this under "Calculated in the lab".
- **Heartbeat Requiem**: 90 s of music made from your latest recorded night (Lyria through the Worker, organ fallback offline), with video export.
- **Heart in a Jar**: a camera pulse reading that can stand in for a missing watch resting heart rate.
- **Bedroom Ghosts**: the ghosts in your room, in AR (SceneView) or on a flat scene.
- **Future Self**: a video call with yourself at an older age, in two futures (keep or change your habits). See below.

## Future Self

- **On-device call**: your photo aged on the phone with a GL shader, and Gemini Live's own voice.
- **Real (lab) call**: a one-time setup (consent line, a short script video, a photo) goes to a GPU lab that ages the face (SAM), clones and ages your voice (Chatterbox, Parselmouth), animates it (LivePortrait) and lip-syncs it (MuseTalk). Clips come back as 25 FPS packed-alpha MP4 at 1440 x 1280. Gemini Live writes the replies.
- The lab runs on **Colab** (T4, `lab-server/lab_server.ipynb`) or **Modal** (L4, `lab_modal/app.py`, weights in a Modal Volume). The phone only reaches it through the Worker (`/lab` and `/lab-modal`). Modal shuts the lab down after 10 idle minutes; the next call wakes it.
- Preparation runs as a background job with a notification. A small capsule at the top says when your future self is ready. The opening greeting is cached on the phone for your exact looks-age and reused.
- The phone keeps the recording and the rendered idle loop, voice and fillers in app-private storage (400 MB cap), so a lost lab session is restored without recording again. "Delete my face and voice" removes all of it, on the phone and in the lab. Under-18 faces are refused.

## Demo mode

Demo mode loads bundled sample data so you can use the whole app without a watch. **The older days in the sample data are synthetic.**

## Stage lighting

The Home stage is a carved jack-o'-lantern, ray-traced in Blender (Cycles) and blended at runtime. The floor, the pumpkin, each digit 0-9 in the left and right slot, and the light from inside the pumpkin are baked into separate images. The app adds the inside light times the bad-night flicker, lets the pumpkin float slightly, and draws live dust and the ghosts on top.

To re-bake (Blender 4.2 LTS, not in the repo):

```
blender -b -P scripts/render_stage.py -- --scene pumpkin --bake
python scripts/pack_pumpkin.py --raw build/stage/raw --out app/src/main/assets/stage
```

The digits use Nunito Black under the SIL Open Font License 1.1 (`scripts/stage/fonts/Nunito-OFL-LICENSE.txt`).

## Deploy the ghost doctor

The ghost doctor is one file, `worker/ghost_doctor/worker.js`, with no dependencies. It needs two secrets: `GEMINI_API_KEY` (your Gemini key) and `APP_TOKEN` (any long random string). Make a token in PowerShell:

```
-join ((48..57) + (65..90) + (97..122) | Get-Random -Count 40 | ForEach-Object { [char]$_ })
```

**Option A: Cloudflare dashboard (no install)**

1. Sign in at dash.cloudflare.com. Open Workers & Pages, then Create, then Create Worker. Name it `ghost-doctor` and deploy the sample.
2. Click Edit code, replace everything with the contents of `worker/ghost_doctor/worker.js`, and deploy.
3. Open the Worker's Settings, then Variables and Secrets. Add `GEMINI_API_KEY` and `APP_TOKEN`, each as type Secret.
4. Copy the Worker URL (`https://ghost-doctor.<your-subdomain>.workers.dev`).

**Option B: wrangler (Node 18 or newer)**

```
cd worker\ghost_doctor
npx wrangler login
npx wrangler deploy
npx wrangler secret put GEMINI_API_KEY
npx wrangler secret put APP_TOKEN
```

**Point the app at it.** Copy `local.properties.example` to `local.properties` (it is git-ignored) and set `GHOST_DOCTOR_URL` to the Worker URL and `GHOST_DOCTOR_TOKEN` to the same token. Then build the app.

**Check it with curl** (PowerShell; replace the URL and token):

```
cd worker\ghost_doctor
curl.exe -s -X POST https://ghost-doctor.YOU.workers.dev -H "Content-Type: application/json" -H "X-App-Token: YOUR_TOKEN" --data-binary "@samples/narration.json"
curl.exe -s -X POST https://ghost-doctor.YOU.workers.dev -H "Content-Type: application/json" -H "X-App-Token: YOUR_TOKEN" --data-binary "@samples/chat.json"
curl.exe -s -o NUL -w "%{http_code}" -X POST https://ghost-doctor.YOU.workers.dev -H "X-App-Token: wrong" --data-binary "@samples/narration.json"
curl.exe -s -o NUL -w "%{http_code}" -X POST https://ghost-doctor.YOU.workers.dev -H "X-App-Token: YOUR_TOKEN" --data-binary "@samples/too_big.json"
```

The first two print `{"message": ...}`. The last two print `401` and `413`. `node worker/ghost_doctor/live_check.mjs` runs the same checks against the deployed Worker, reading the URL and token from `local.properties`.

**If replies are slow or say "The spirits lost signal".** The Worker tries `gemini-3.5-flash`, then `gemini-flash-latest`. When both fail it answers 502 with a `tries` list (model, time, error kind), and the phone logs it under `GhostDoctorClient`. A `429` means the Gemini key is out of quota: put a key with free quota in `GEMINI_API_KEY`. The Future Self calls use the same key.

**About the token.** `X-App-Token` only slows down casual abuse. The token ships inside the APK, so anyone who unpacks the app can find it. The Worker also accepts POST only, caps the body at 16 KB and the reply length, and logs errors only, never request bodies.

**If Gemini refuses the location.** If the Worker's logs show `location_not_supported`, uncomment the `[placement]` lines in `wrangler.toml` and deploy again (or turn on Smart Placement in the Worker's settings), so the Worker runs near Google's servers.

**Local dev only.** `tools/start_ghost_doctor_proxy.py` runs the original Python code on your PC, for trying prompt changes with curl. The app no longer uses it: it only talks HTTPS to the Worker. `node worker/ghost_doctor/test_worker.mjs` tests the Worker with a fake Gemini; `python tools/compare_prompts.py build/prompts.json` followed by `node worker/ghost_doctor/test_worker.mjs build/prompts.json` checks its prompts match the Python code exactly.

## Galaxy Watch

The watch shows the same pumpkin: a watch app, a Tile, a complication (the age, for any watch face) and a Hauntspan watch face with analog hands. The watch computes nothing: after each age update the phone sends only the age, range, pace, ghost count and a ready-made pumpkin image through the Wearable Data Layer. Without new data for 2 days the watch says "The spirits haven't visited lately".

- `wear/`: the watch app, Tile and complication (same app id as the phone, so they pair).
- `watchface/`: the watch face, Watch Face Format with no code.
- `tools/make_wear_assets.py` remakes the icon, hands and face preview after a stage re-bake.
- The watch face has the age baked in. When the age changes, run `tools/update_watchface_age.ps1 -Watch IP:PORT`: it pulls the latest images from the watch, remakes the age-only flicker (`tools/make_face_flicker.py`), then rebuilds and reinstalls the face.

Install over wireless ADB: on the watch turn on Developer options, ADB debugging and Debug over Wi-Fi, then `adb pair` and `adb connect` with the address it shows, and `adb install` both `wear-debug.apk` and `watchface-debug.apk`.

The watch app shows the nine rooms as capsule cards in a round list; tapping a room opens its detail.

## Build the APKs

```
.\gradlew :app:assembleDebug :wear:assembleDebug :watchface:assembleDebug
```

The APKs are in each module's `build\outputs\apk\debug\` folder. The phone APK carries `GHOST_DOCTOR_URL` and `GHOST_DOCTOR_TOKEN` from `local.properties`, so anyone with the APK can find them (see "About the token").

## Run the tests

```
.\gradlew testDebugUnitTest
node worker\ghost_doctor\test_worker.mjs
cd lab-server; python -m pytest -q tests
```

## Credits

Fonts, bundled in the app (nothing is downloaded):

- Metal Mania by Open Window, SIL OFL 1.1 ([licence](third_party/fonts/MetalMania-OFL.txt)). Used for screen titles.
- Special Elite by Astigmatic, Apache 2.0 ([licence](third_party/fonts/SpecialElite-LICENSE.txt)). Used for section headers, card titles, chart labels, the Ghost Doctor's chat and short captions.

AI art: Trends background collage generated with AI. Future Self call backdrop generated with AI.

Future Self voice is your own voice, cloned and aged with AI.

## Not a medical test

The age is an estimate of the risk profile your habits would carry. Most of the research comes from older adults, so the number is rough for people under 30.
