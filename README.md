# Hauntspan

An Android app that reads Galaxy Watch health data through Samsung Health on the phone and turns it into an equivalent age. The age is shown as a haunted house with a ghost doctor.

Built for Kiroween 2026 (Frankenstein category). The method follows `docs/SPEC.pdf` (Section 8 overrides earlier sections). Specs, steering and hooks are in `.kiro/`.

## What it is

- Kotlin and Jetpack Compose, minSdk 29, Java 17. Room for the cache, WorkManager for sync.
- Samsung Health Data SDK 1.1.0 (the `.aar` is in `app/libs`), read only, developer mode.
- Nine habits are compared with health targets. Each adds or removes years. The result is a median and a likely range from a Monte Carlo run. All numbers live in `Evidence.kt` with their citations.
- The ghost doctor narrates a weekly summary and answers questions. Only summary numbers leave the phone. It runs on a Cloudflare Worker (`worker/ghost_doctor/worker.js`); the Gemini key is a Worker secret, never in the app or the repo.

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

The first two print `{"message": ...}`. The last two print `401` and `413`.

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

## Run the tests

```
.\gradlew testDebugUnitTest
```

## Credits

Fonts, bundled in the app (nothing is downloaded):

- Metal Mania by Open Window, SIL OFL 1.1 ([licence](third_party/fonts/MetalMania-OFL.txt)). Used for screen titles.
- Special Elite by Astigmatic, Apache 2.0 ([licence](third_party/fonts/SpecialElite-LICENSE.txt)). Used for section headers, card titles, chart labels, the Ghost Doctor's chat and short captions.

AI art: Trends background collage generated with AI. Future Self call backdrop generated with AI.

Future Self voice is your own voice, cloned and aged with AI.

## Not a medical test

The age is an estimate of the risk profile your habits would carry. Most of the research comes from older adults, so the number is rough for people under 30.
