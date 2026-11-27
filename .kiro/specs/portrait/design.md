# The Portrait - design (v5: shader route only)

## Flow

```
Breakdown card "Set up my portrait" -> setup screen ("Your photos never leave this phone.")
  -> Take a selfie (system camera, front facing hint) | Pick from gallery (system photo picker)
  -> face check (exactly one face, eyes far enough apart) -> else "Retake: one face, ..."
  -> square crop around the face, 1024 px -> original.jpg
  -> shader route builds stage_0..4.jpg from the original (never chained)
Breakdown card: stage from the age gap -> Rot (stage crossfade) or Critters (original) + overlay
Tap -> full-screen frame (gold frame, candle light, overlay, demo slider)
```

No network code at all in the portrait package.

## D-1 Files
- `app/.../portrait/PortraitStage.kt` (pure): `forGap`, thresholds, overlay counts for a
  fractional stage.
- `app/.../portrait/CritterSim.kt` (pure): flies and spiders, fixed pools, seeded.
- `app/.../portrait/Cracks.kt` (pure): seeded crack polylines (used by the shader route and the
  frame decay).
- `app/.../portrait/PortraitStore.kt`: files in `noBackupFilesDir/portrait/`, prefs
  (`portrait_prefs`: style, no spiders, last shown stage), a StateFlow, `deleteAll()`.
- `app/.../portrait/PortraitBuilder.kt`: decode with EXIF rotation, face check, square crop,
  the 5 shader stages.
- `app/.../ui/portrait/PortraitOverlay.kt`: Canvas critters, webs, dust, mould, cracks, drips.
- `app/.../ui/portrait/PortraitViews.kt`: card, framed portrait, full-screen screen, setup screen,
  demo slider.
- `BreakdownScreen.kt`: the card first, above the room cards. `NavGraph.kt`: `portrait` and
  `portrait_setup` routes. `AboutScreen.kt`: Portrait style, No spiders, Delete my portrait, and
  the privacy line.
- Manifest: a FileProvider for the camera's output file in `cacheDir/portrait_cam/`, deleted
  right after it is read.

## D-2 Face check (`android.media.FaceDetector`)
- Bitmap scaled to max 640 px, RGB_565, even width. Up to 3 faces asked for.
- Pass: exactly one face, confidence >= 0.4, eye distance >= 12% of the image width.
- Eyes: the detector gives the eye midpoint and eye distance; left/right eye = midpoint -/+ half the
  distance.
- Crop: square centred on the eye midpoint, shifted down 0.4 x eye distance, side = 4.2 x eye
  distance (clamped to the image), scaled to 1024 px.

## D-3 Shader route (on-device, minSdk 29, no AGSL)
From the original, s = stage / 4:
1. Colour (ColorMatrix): stage 0 warm and a little more saturated; then saturation 1 - 0.85 s,
   a cool grey-green tint from stage 3, brightness down 0.25 s, contrast down a little.
2. Eyes: radial dark gradient at each eye, radius 0.45 x eye distance, depth 0.1 + 0.65 s
   (none at stage 0).
3. Cheeks: soft dark ovals under the eyes from stage 3.
4. Vignette: darker edges, more with the stage.
5. Cracks: `Cracks.generate(seed, count, ...)`: random-walk branches; drawn as a dark line with a
   lighter edge. Stage 2 fine hairlines (8), stage 3 visible (18), stage 4 heavy (32) plus a few
   flaking patches (light-edged irregular polygons).
6. Stage 4 extra: blotchy dark patches (seeded soft circles).
Seed is fixed, so a rebuild gives the same picture.

## D-4 Stage mapping and animation
- `PortraitStage.forGap(gap)`: gap rounded; <= -3 -> 0, -2..0 -> 1, 1..3 -> 2, 4..6 -> 3,
  >= 7 -> 4. Thresholds in one list (design choice).
- No age yet (calibrating): gap 0 -> stage 1.
- Last shown stage in prefs. On showing, animate from it to the current one, 2 s per change,
  FastOutSlowIn; then store the new one. Animations off: jump, no animation.
- Rot at fractional f: draw stage floor(f), then stage ceil(f) at alpha frac(f). Critters: the
  original only.

## D-5 Overlay
- Inputs: f (0..4), time, no-spiders, frozen (animations off).
- Counts from f by linear blend between the stage table rows (PR-6.2): flies 0,2,4,6,10;
  spiders 0,0,0,1,2 (0 with No spiders); web size and count; mould, cracks, drip lengths.
- Leaving flies fly out past the frame edge before they are hidden; arriving ones fly in.
- Fly: wander (turn noise, speed 30-90 dp/s), pauses 0.3-1.5 s, from stage 3 some land 1-3 s.
  Body: dark ellipse, two faint wing ellipses.
- Spider: on the frame edge, bursts 0.2-0.6 s, freezes 0.8-3 s. At stage 4 the second one drops on
  a thread from the top, hangs, climbs back. Drawn with 8 two-segment legs.
- Webs: radial spokes plus a spiral in the corners. No spiders: one more web per spider, bigger.
- Frame decay: seeded mould spots, cracks (hairline at 3, deep at 4), dark drips from the top at 4.
- Clock: `withFrameNanos` in a `LaunchedEffect` that runs while the lifecycle is RESUMED. Frozen:
  the sim is stepped once to a fixed time and drawn still. Fixed arrays, no allocation per frame.

## D-6 Frame
- Dark gold frame: layered strokes (#5A4318 to #C8A04A highlight), inner black bevel.
- Candle light: warm radial gradient from the top left with the pumpkin's `LampFlicker` (steady
  mode, so no dips on Breakdown or full screen). Animations off: still.

## D-7 Demo slider
- Demo mode only. Long-press the bottom edge of the full-screen frame to show a slider 0..4. It
  sets f for the portrait and the overlay. Hidden again by a second long-press.

## D-8 Privacy
- `noBackupFilesDir` is never in Auto Backup or device transfer.
- No network code in the portrait package; a unit test scans its sources for network classes.
- The camera's temporary file is deleted right after it is read.

## v6 design (background and frame)

### Draw order (inside the frame)
```
wall (bg stage) -> window (bg stage) -> pumpkin + glow (flicker) -> mist (drifting)
  -> person cutout (stage crossfade, masked) -> candle light -> frame (person stage) -> critters
```

### D-10 Cutout
- Library: `com.google.mlkit:segmentation-selfie` (bundled, on-device, about 4.5 MB).
  `SINGLE_IMAGE_MODE`, raw size mask off (mask at the input size, 1024 px).
- Mask: confidence 0..1 -> smoothstep(0.35, 0.75), then blurred about 6 px. This feathers the
  edge and keeps soft hair. Saved as an 8-bit `mask.png` (1024 x 1024).
- Drawing: each stage image is drawn, then the mask is applied with DST_IN in an offscreen layer.
  The masked stage bitmaps are made once per portrait and kept in memory (5 x 4 MB, the same as
  now, because they replace the unmasked ones).
- No mask (no person found): draw as v5, no background.

### D-11 Parlour (procedural, `ParlourArt.kt`)
- Made with Canvas paths and gradients, seeded; nothing loaded from files.
- Wall: vertical gradient #29182E -> #492A34; a damask wallpaper pattern (repeated fleur shapes
  at low contrast); a dado rail. Stains (bg 1-2): seeded soft brown-purple blots, damp tide lines
  at 2. Peeling (bg 3): curled strips with a pale back side and shadow.
- Window (left of the head, tall arch): night sky gradient, a moon with a soft halo, bare branch
  silhouettes (seeded recursive branches), mullions. Bg 2: one cracked pane (crack lines from a
  point). Bg 3: a cobweb in the top corner of the window.
- Pumpkin (right, on a small side table): a carved face, with glow #AD532F as a separate layer.
  Glow strength = flicker x stage factor (1.0, 1.0, 0.9, 0.65 for bg 0-3). Bg 0 = steady.
- Mist: two wide soft-noise strips (baked once), drifting sideways at 6 and 10 px per second,
  alpha about 0.25, near the floor.
- Softer than the person: wall and window baked at 0.8 brightness, with a light blur.
- Cache: wall + window + table baked into one bitmap per bg stage (0-3), at the frame's draw size,
  made on first need. Mist strips baked once. Fractional stages crossfade two cached bitmaps.

### D-12 Flicker
- `LampFlicker` with the same seed and the same unsteady flag as Home's stage lamp (the bad-night
  signal `StageSignals.badSleep`, as in `HauntedStage`). Only the small pumpkin glow uses it,
  never the whole picture.
- Animations off: glow at its steady level.

### D-13 Themed frame (`FrameArt.kt`)
- Frame band stays 6% of the width, so the critters' edge walk is unchanged. Ornaments overhang
  into the picture a little: bat wings at the top corners, the skull keystone at top centre, the
  nameplate at the bottom centre.
- Gold: layered gradient strokes (#3A2A0E, #6B5020, #C8A04A highlight), carved look from a dark
  inner stroke and a light outer stroke on each ornament path.
- Vines: seeded curling tendrils along both sides, with small leaves and two tiny pumpkins.
- Nameplate: brass gradient plate with an engraved "Hauntspan age: 34" (the weekly age rounded;
  "Hauntspan age: -" while calibrating).
- Decay per person stage (whole stages baked, crossfaded): 0 polished (bright highlight);
  1 dust (pale specks, a duller highlight); 2 tarnish (dark brown blend over the gold);
  3 verdigris (green-blue patches) and chipped gilding (dark chips); 4 all of that plus a crack
  through the bottom-right corner.
- Cache: one frame bitmap per stage 0-4, made on first need, at the draw size.

### D-14 Styles and stages
- Rot: person stage f; bg stage = min(3, max(0, f - 1)); frame stage f.
- Critters: the original, cut out, over bg stage 0 and frame stage 0. Critters still follow f.
- Demo slider drives all three.

### D-15 Cost
- Per frame: up to 4 cached bitmap draws for bg and frame, 2 mist strips, 1 glow gradient, the
  person (1-2 bitmaps), the overlay. No allocation per frame.
- Memory: bg 4 + frame 5 bitmaps at draw size (about 1000 px: 4 MB each, 36 MB at most). Only
  the 2 stages around f are kept, so about 16 MB in use.
