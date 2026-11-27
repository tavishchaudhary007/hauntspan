# The Portrait - requirements

A Dorian Gray style portrait of the user that rots or heals with their Hauntspan age.

Version 4 (27 Nov 2026): Gemini image models have no free API tier, so there is no Gemini route.
The user makes the 5 stages outside the app (Google AI Studio playground) and imports them. The app
makes no network call for the portrait. v2 kept: Breakdown placement, critter overlay, No spiders,
Portrait style.

**Version 5 (27 Nov 2026, user: "go with the shader route for now")**: all 5 stages are built
on-device with the shader route (PR-4.5) from the original selfie. The import flow (PR-3.5,
PR-3.6, PR-4.1 to PR-4.4) and the README section PR-11.1 are deferred, not dropped. Rot is the
default once the shader stages are built (they always are, right after the selfie is saved).
Face checks use Android's built-in on-device face detector (`android.media.FaceDetector`), so no
new library and no download: it finds faces and the eyes, but not head turn, so PR-3.3 checks
"exactly one face, eyes at least 12% of the image width apart".

Out of scope: ghosts, the age model, the pumpkin stage, the ghost doctor and the Worker (all
unchanged). Home keeps only the pumpkin.

## PR-1 Style
- PR-1.1 "Portrait style" in About -> Settings, two choices:
  - **Rot**: the 5 stages crossfade, with the decay overlay (PR-6) on top.
  - **Critters**: the original photo, unchanged, with only the overlay.
- PR-1.2 Default: Critters until all 5 stages are imported. Rot can still be picked earlier; missing
  stages are then filled on-device (PR-4.5).

## PR-2 Privacy note
- PR-2.1 No consent screen. The setup screen and About carry one line: "Your photos never leave
  this phone."

## PR-3 Set up my portrait
- PR-3.1 The Portrait screen has "Set up my portrait" (and "Change my portrait" once set up).
- PR-3.2 Step 1, original: take a selfie or pick one from the gallery.
- PR-3.3 The original must have exactly one clear, front-facing face (ML Kit face detection,
  on-device): head turn and tilt within 15 degrees, face at least 30% of the image width.
  Otherwise: "Retake: one face, looking straight at the camera."
- PR-3.4 The original is cropped square around the face, scaled to at most 1024 px.
- PR-3.5 Step 2, "Import 5 stages": five labelled slots, 0 Healthy, 1 Tired, 2 Grey, 3 Sunken,
  4 Decayed. Each is picked from the gallery and shows a thumbnail with Replace.
- PR-3.6 Saving needs only the original. With no stages imported the portrait is Critters only.

## PR-4 Importing stages
- PR-4.1 Each imported stage is scaled to at most 1024 px.
- PR-4.2 Alignment: ML Kit face landmarks on the stage and the original; the stage is scaled and
  shifted so its eyes line up with the original's, then cropped to the original's square. So the
  crossfade does not jump.
- PR-4.3 Identity check: landmark ratios (eye spacing, nose-to-mouth, jaw width, face box position)
  compared with the original. Past tolerance, or no face found: warn "This one doesn't look like
  you" with Keep anyway or Replace. Never block.
- PR-4.4 No face found in a stage: it cannot be aligned, so it is kept centre-cropped, with the
  same warning.
- PR-4.5 Missing stages are filled on-device with the shader route from the original: desaturate
  and grey the skin, darken the eye areas from the landmarks, add a procedural paint-crack layer;
  strength rises with the stage. Never built from another stage.

## PR-6 Decay overlay (v2, unchanged)
- PR-6.1 Live Compose Canvas layer on top of the portrait, driven by the stage (0-4, fractional
  while animating). All art procedural or self-drawn vectors; no third-party assets.
- PR-6.2 Per stage:

  | Stage | Flies | Spiders | Webs | Frame |
  |---|---|---|---|---|
  | 0 | none | none | none | clean |
  | 1 | 1-2, slow | none | faint dust | clean |
  | 2 | 3-4 | none | small, one corner | light mould spots |
  | 3 | 5-6, land and take off | 1, crawls along the frame edge | bigger | hairline cracks |
  | 4 | swarm, max 10 | 2, one drops on a thread | thick | deep cracks, dark drips from the top |

- PR-6.3 Motion: flies wander at random with pauses; spiders move in short bursts, then freeze.
- PR-6.4 60 fps and cheap (no allocation per frame). Paused when the screen is not visible.
- PR-6.5 "No spiders" toggle in Settings: spiders are replaced by more cobwebs.

## PR-7 Showing it
- PR-7.1 Stage from the gap = Hauntspan age minus real age (design choice, tunable):
  gap <= -3 -> 0; -2..0 -> 1; 1..3 -> 2; 4..6 -> 3; >= 7 -> 4. Gaps are rounded to whole years.
- PR-7.2 Bad week (stage up since it was last shown): animate rotting to the new stage; critters
  arrive, cracks spread. Good week: animate healing; critters leave, cracks fade. About 2 s, eased.
- PR-7.3 Rot between stages: crossfade the two stages plus a light colour tween for in-between
  frames. Critters: the original only; only the overlay changes.
- PR-7.4 Place: a Portrait card at the top of Breakdown, above the room cards. Tap opens a
  full-screen frame: dark gold frame, candle-flicker light matching the pumpkin glow.
- PR-7.5 Not set up: the card says "Set up my portrait".

## PR-8 Animations off
- PR-8.1 With system animations off: no crossfade, no flicker; show the current stage; critters
  frozen in place. No flashes ever.

## PR-9 Demo
- PR-9.1 In demo mode, a hidden slider on the full-screen portrait (long-press the frame's bottom
  edge) scrubs stage 0 to 4. It drives the portrait and the overlay.

## PR-10 Storage
- PR-10.1 Original and stages in app-private storage only (`noBackupFilesDir/portrait/`): never in
  the repo, never in Android backups or device transfer.
- PR-10.2 "Delete my portrait" in About wipes the folder and the portrait settings, with a confirm.
- PR-10.3 Portrait code makes no network call. Images never go to logs, the ghost doctor or the
  watch.

## PR-11 Docs
- PR-11.1 README: a short "Making your 5 stages" section: the user made theirs in the Google AI
  Studio playground from one selfie, a new chat per stage, with the prompts in design D-3.

## PR-12 Checks
- PR-12.1 Import all 5; import only some (rest filled on-device); import a different person (the
  warning shows, Keep anyway works).
- PR-12.2 Airplane mode: everything works.
- PR-12.3 Both styles at every stage; No spiders; animations off.
- PR-12.4 Logged in docs/BUILD_LOG.md.

## Version 6 (28 Nov 2026): Halloween background and themed frame
Everything built in v5 stays as it is: person shader, stages, critters, style option, demo slider,
placement. Ghosts unchanged.

### PR-13 Cutout
- PR-13.1 The v5 portrait does not cut the person out. Add ML Kit Selfie Segmentation (on-device,
  bundled model, no download) to make a person mask from the original.
- PR-13.2 Soft feathered edge (no hard outline, hair keeps its wisps).
- PR-13.3 The mask is made once at setup and saved next to the original (`mask.png`, app-private,
  no backup). A portrait made before v6 gets its mask the first time it is shown.
- PR-13.4 The same mask cuts out every stage (all stages share the original's framing).
- PR-13.5 If no person is found, the portrait shows as in v5 (no background), with no error.

### PR-14 Haunted parlour background
- PR-14.1 Behind the person: a dark Victorian parlour in the stage palette (purple #29182E to
  #492A34, warm glow #AD532F): a tall moonlit window with bare branches, a small carved pumpkin
  glowing on a side table, old wallpaper, soft drifting mist.
- PR-14.2 Self-made, procedural; no third-party assets. Layers: wall, window, pumpkin glow, mist.
- PR-14.3 Mist drifts slowly. The pumpkin glow uses the Home stage's flicker (LampFlicker, steady
  or unsteady exactly as on Home).
- PR-14.4 Background stage = max(0, person stage - 1), never past 3:
  0 clean wallpaper, steady glow; 1 faint stains; 2 damp stains, one cracked window pane;
  3 peeling wallpaper, cobwebs in the window corner, glow weaker.
- PR-14.5 Slightly darker and softer than the person, so the face reads first.

### PR-15 Themed frame
- PR-15.1 Ornate gothic frame in dark gold: carved bat wings at the top corners, pumpkin vines and
  tendrils along the sides, a small skull keystone top centre, a brass nameplate at the bottom
  reading "Hauntspan age: <age>".
- PR-15.2 Decays with the person's stage: 0 polished gold; 1 light dust; 2 tarnish; 3 verdigris and
  chipped gilding; 4 a crack through one corner.
- PR-15.3 Critters are drawn on top of the frame.

### PR-16 Rules
- PR-16.1 Critters style: background and frame stay at stage 0.
- PR-16.2 Static layers are cached per stage; only mist, glow flicker and critters animate.
- PR-16.3 Paused off screen. Animations off: one still frame.

### PR-17 Checks
- PR-17.1 All stages in both styles; hair edges on the cutout; animations off.
- PR-17.2 Logged in docs/BUILD_LOG.md.
