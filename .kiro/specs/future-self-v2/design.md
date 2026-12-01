# Future Self v2: design

## Pure cores (unit-tested, no Android)
- `futureself/TwoFutures.kt`: `Future` (A or B), `FutureLook` (label, age, looksAge, habit), `TwoFutures.build`.
  Age maths per FSV2-2. The Younger enum entry is deleted; `Timeline` becomes `AS_IS` (A) and `FIXED` (B)
  ids kept ("as_is", "fixed") so lab cache keys and the Worker stay compatible.
- `futureself/CallController.kt`: state machine. `start()` is a compare-and-set on `Idle`. It takes a
  `LiveFactory` so tests pass a fake. `switchTo(future)` is allowed in Live at any time and sends one
  context turn. `hangUp()` runs the ordered teardown (audio, players, end card, pop) and is idempotent.
  The controller holds `startedAtMs`; the ViewModel only reads it. Fallback toggles `fallback = true` on
  the same session and history.
- `futureself/PackedAlpha.kt`: pure maths for the packed frame. Frame is W x H; colour is the left W/2,
  matte the right W/2. `unpack(color, matte) = (rgb * matte, matte)` premultiplied. The GLSL in
  `PackedAlphaShader` is the same formula, and the test checks both against sample values.
- `lab/LabStatus.kt`: parse `{"stage": "...", "pct": n, "ready": [..]}` into `LabStatus`; the line shown
  is chosen from the stage ("Ageing your face...", "Learning your voice...", "Waking them up...").
- `futureself/FaceCreases.kt`: builds crease polylines from landmark indices, and the exclusion mask
  (rasterised loops: outer lip, eyes, nostrils, 3 px feather). `FaceCreases.excluded(x, y)` gives 0..1.
  The GLES renderer uploads the same loops as a mask texture each frame; the mask is multiplied into all
  aging layers. The old PNG textures are removed from the layers.

## Lab server
- `cache.TIMELINES = ("as_is", "fixed")`; `/setup` takes `as_is` and `fixed` only (plus `chronological`).
  `voice.TIMELINE_SHIFT`: as_is (declining) pitch 0.97, pace 0.92; fixed pitch 1.0, pace 1.0.
- `composite.py`: no room. Output is packed alpha 1440 x 1280 (two 720 x 1280 halves), H.264, matte from
  the MediaPipe selfie segmenter with a 3 px Gaussian feather. `packed_size()` is tested.
- `motion.py`: `SegmentScheduler(durations, rng)` cuts footage into 2-4 s segments, picks randomly, never
  repeats a segment inside 30 s; crossfade at the pair with the closest head pose. Driving footage comes
  from a new optional upload `script_video` (recorded while the script is read); the old 10 s clip is kept
  only as a fallback when it is missing. Amplitude scale: as_is 0.7, fixed 1.0.
- `GET /status?session_id=`: `{stage, pct, ready}`; stages `aging`, `voice`, `motion`, `fillers`, `done`.
- `DELETE /data`: wipes every session for the caller token (single user lab), same as shutdown wipe.
- `aging.estimate_age(photo)` (SAM encoder side or the age head); under 18 -> `/setup` returns 422
  `{"error": "under_18"}`. The lab never de-ages: ages below the real age are clamped to the real age.
- Worker: `/lab/status`, `/lab/data` (DELETE) added to the allow-list.

## Android
- `CallController` is owned by `FutureSelfViewModel`; the screens read its `StateFlow`.
- Two `TextureView` players with a 400 ms alpha crossfade; the outgoing player's volume ramps to 0 in
  the same 400 ms.
- Call backdrop: the existing AGSL light-ray shader plus pumpkin glow; `CallGrade` holds the per-future
  tint, interpolated by the switch.
- Loading: `ReckoningScene` (Canvas), then `CalmLoop` with `/lab/status` lines. Prepared futures cached
  in no-backup storage, keyed by hash(photo, voice).
- End card, Settings entry and demo mode as in the requirements.

## Pumpkin (FSV2-11)
- `futureself/CallPumpkin.kt` (pure): `PumpkinPlacement.place(personBox, screen)` returns centre and radius (35% of screen height, on the emptier side, shelf lift, never inside the face box; lower-corner fallback). `PumpkinState` blends fresh and rotten by `t` (saturation, edge darkening, squash up to 4%, flicker depth, fog alpha). `PumpkinNumber` gives the 600 ms candle-out and candle-in (starts with the crossfade, ends 200 ms after it).
- `ui/futureself/CallPumpkinView.kt`: calls `StageCompositor.build(context, layout, looksAge)` (the Home path), draws `pumpkin` and `pumpkinGlow` cropped to the pumpkin, with a blur and the state from `PumpkinState`. The end card uses the same view at small size.
