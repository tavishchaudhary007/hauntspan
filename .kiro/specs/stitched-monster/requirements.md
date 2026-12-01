# Stitched Monster (Trends): requirements

v2, 28 Nov 2026: painted art replaces the v1 hand-drawn Canvas body. A full-body stitched monster
at the top of Trends, above the age-over-time chart. Each of the nine habits is one body part,
marked as a region on the art. Healthy parts look alive; weak parts turn grey, with loose stitches
and sparks. Tapping a part shows its number.

Unchanged: Home, Breakdown and About screens, the portrait, the watch app, the ghosts and the age
maths. No new data sources. No network code.

## SM-1 Body map (one part per habit)
| Part | Habit (metric key) | Starting region (x, y normalised) |
|---|---|---|
| Brain | Sleep duration (`sleep_duration`) | x 0.46-0.60, y 0.04-0.10 |
| Eyes | Sleep consistency, SRI (`sleep_consistency`) | x 0.48-0.58, y 0.12-0.15 |
| Neck bolts | Zone 4-5 minutes (`hr_zones_high`) | x 0.43-0.47 and 0.57-0.61, y 0.15-0.18 |
| Heart | Resting heart rate (`resting_hr`) | x 0.51-0.59, y 0.26-0.34 |
| Lungs | VO2max (`vo2max`) | x 0.46-0.62, y 0.25-0.36, without the heart |
| Belly | Body fat (`lean_mass`, shown as lean mass %) | x 0.48-0.60, y 0.37-0.45 |
| Arms | Strength (`strength`) | reaching x 0.21-0.45, y 0.20-0.37; hanging x 0.70-0.80, y 0.25-0.49 |
| Wrist veins | Zone 1-3 minutes (`hr_zones_low`) | x 0.74-0.80, y 0.49-0.57 |
| Legs | Steps (`steps`) | x 0.28-0.73, y 0.53-0.98 |

## SM-2 Data
- SM-2.1 Only the existing age model output: years per habit (`perMetricYears`), current value
  (`MetricSeriesBuilder.current`, as on Breakdown) and target (`MetricCatalog`). Same real age as
  Home and Breakdown.
- SM-2.2 Works in demo mode with the sample data.
- SM-2.3 Not enough data: a faint dashed outline, and "Not enough data yet" on tap.

## SM-3 Part states (from the years that habit adds)
- SM-3.1 Alive: years <= 0. Full colour plus a soft glow on the part.
- SM-3.2 Patched: 0 < years < 1.0. The part desaturated about 50%, a few loose stitch marks over
  its edge.
- SM-3.3 Failing: years >= 1.0. The part fully grey and slightly darkened, split stitches, small
  sparks every few seconds.
- SM-3.4 Thresholds are constants in one place and unit tested.
- SM-3.5 Desaturation only inside each region (clip path + ColorMatrix); the rest of the image is
  untouched.

## SM-4 Art
- SM-4.1 Base image `res/drawable-nodpi/stitched_monster.png` (831 x 1296).
- SM-4.2 At the top of Trends, fit to the width with the aspect ratio kept.
- SM-4.3 Its dark purple edges fade into the light-ray backdrop: no hard rectangle.
- SM-4.4 Regions are polygons in normalised image coordinates (0-1, x across, y down) in one data
  file, `MonsterRegions.kt`. A debug overlay outlines every region (a toggle in the app, a preview,
  and `tools/monster_regions_overlay.py` for tuning against the art).

## SM-5 Part effects (drawn on top in Canvas)
- Heart: slow pulsing red glow when alive; a stuttering dim pulse when failing.
- Lungs: gentle brightness breathing when alive; none when failing.
- Neck bolts: blue electric arcs when alive; dark when failing.
- Wrist veins: blue glow pulse when alive; faded when failing.
- Brain: soft glow when alive; flickering grey when failing.
- Eyes: a subtle glint when alive; dim when failing.
- Arms and legs: seams glow faintly when alive; loose dangling stitch threads when failing.
- No flashing: any flicker stays under 3 a second.

## SM-6 Interaction
- SM-6.1 Tap a part: a small card with the part and habit name, current value with units, target,
  years added or removed, state, and a link to that habit's page on Breakdown.
- SM-6.2 Hit testing uses the region polygons, front part first (heart over lungs). Targets at least
  48 dp; small regions (bolts, eyes) get a bigger hit area.
- SM-6.3 Caption under the monster: "Each part is a habit. Grey means it's ageing you."

## SM-7 Accessibility and performance
- SM-7.1 Each part is a TalkBack element, e.g. "Heart, resting heart rate 62 bpm, alive, minus 0.8
  years".
- SM-7.2 All motion stops when animations are off or battery saver is on (same rule as the ray
  backdrop); the clock runs only while the page is resumed.
- SM-7.3 The bitmap is decoded once at display size; no allocations in the draw loop; 60 fps.
- SM-7.4 No network code in this feature (tested).

## SM-8 Tests
- SM-8.1 Unit tests: habit-to-part mapping, state thresholds, polygon hit testing (including heart
  over lungs and the small-region target), not enough data.
- SM-8.2 Compose previews: all alive, all failing, mixed, demo mode, and the debug region overlay.

## Version 3 (28 Nov 2026): layered art brought to life
Replaces the single `stitched_monster.png` (v2) with layers that share one 831 x 1296 canvas and
are drawn at the same origin and scale. Regions (SM-1, `MonsterRegions.kt`), states (SM-3), the
card, caption, TalkBack (SM-6, SM-7) and the data rules (SM-2) are unchanged and map to the same
canvas. The v2 edge fade is dropped: the base layer has a transparent background.

### SM-9 Layers and anchors
- SM-9.1 `res/drawable-nodpi/`: monster_base, monster_heart, monster_lungs,
  monster_eyelids_closed, monster_contact_shadow (PNG, transparent).
- SM-9.2 `assets/monster_anchors.json`: canvas size, layer order, heart and lungs boxes and pivots,
  eye centres and eyelid patch, bolt tips, ground line and feet range, body box. UI code reads every
  position from it; no hard-coded pixel numbers.
- SM-9.3 Draw order, bottom to top: contact shadow, base, lungs, heart, heart glow, eyelids, bolt
  lightning and sparks.

### SM-10 Motion
- SM-10.1 Shadow: only the soft contact shadow, as is; its width follows the weight shift by at most 2% (v4); it never moves.
- SM-10.2 Heart: scale around the heart pivot from 1.00 to 1.08 in a lub-dub (quick pulse, smaller
  second pulse, rest) at the user's resting heart rate (demo: the sample value), clamped 40-120 bpm.
  A soft red radial glow pulses with each beat. Failing: an irregular stutter, a smaller pulse, a
  dimmer glow.
- SM-10.3 Lungs: scale around the top of the windpipe, about 4% on a smooth sine at 14 breaths a
  minute with a slight brightness lift on each inhale. Patched 10 a minute, 2%; failing 8 a minute,
  1%, slightly greyer. Only upward from 1.00.
- SM-10.4 Neck bolts: lightning between the bolt tips, a jagged path by seeded random midpoint
  displacement, regenerated every 80-120 ms, a thin white-blue core and a wide soft cyan glow, plus
  short sparks off each tip. Alive: frequent strong arcs. Patched: occasional weak flickers.
  Failing: dark bolts with a rare dying spark.
- SM-10.5 Eyes: the closed-eyelid layer fades in and out over about 150 ms at random 3-7 s
  intervals, with an occasional double blink. Failing sleep consistency: slow, heavy blinks that
  stay closed longer.
- SM-10.6 Idle (replaced in v4, no rotation): see SM-12.

### SM-11 Rules
- SM-11.1 One shared frame clock; no allocations in the draw loop; layers decoded once at display
  size (overlays only inside the rectangles their anchors give); 60 fps.
- SM-11.2 Animations off or battery saver: a calm still frame, eyes open, no motion.
- SM-11.3 Taps open the part card while animating (the tap is un-skewed before the hit test).
- SM-11.4 Animations are decorative and not announced; each part stays a TalkBack element.

### SM-12 Tests
- Unit: anchors JSON parsing, heart rhythm from bpm and clamping, breathing per state, blink
  scheduling, lightning with a fixed seed, the reduced-motion still frame (plus v1/v2 tests).
- Previews: all alive, all failing, mixed, demo mode, reduced motion (and the debug regions).

## v4 (28 Nov 2026, user request): still standing idle instead of sway
- SM-12.1 No rotation at all. The side-to-side sway around the feet is removed.
- SM-12.2 Breathing rise: the whole figure (all layers, shadow excluded) scales in Y from 1.000 to 1.006, origin at the ground line from monster_anchors.json, in step with the lungs cycle. The feet never move.
- SM-12.3 Weight shift: a horizontal skew with its origin at the ground line. Sum of sines with periods 7.3 s, 11.9 s and 17.1 s, normalised; head drift at most 1.5 dp.
- SM-12.4 Settle: every 10 to 16 s (seeded), a bigger slow shift to the other side that eases in over 1.2 s and settles back over 2.4 s. Head drift including the settle never exceeds 2.5 dp.
- SM-12.5 Contact shadow: only its width changes, by at most +-2% following the shift. Same position, no fade.
- SM-12.6 Smooth easing only. One shared frame clock, no allocation in the draw loop. Reduced motion or battery saver: identity transform, a calm still frame.
- SM-12.7 Heart, lungs, blinks and bolts are drawn inside the same transformed layer, so they stay aligned.
- SM-12.8 Tests: feet point fixed under the transform; head drift <= 2.5 dp; reduced motion gives the identity.

## v5 (28 Nov 2026, user request): part highlighting with exact masks

### SM-13 Masks (replace the polygon regions)
- 13.1 Nine masks `mask_brain`, `mask_eyes`, `mask_neck_bolts`, `mask_heart`, `mask_lungs`, `mask_belly`, `mask_wrist_veins`, `mask_arms`, `mask_legs` in `res/drawable-nodpi`, 831 x 1296, white with alpha = coverage.
- 13.2 `monster_anchors.json` has a `part_masks` section (file, bbox, centroid per part). All mask names and boxes are read from it; none are written in UI code.
- 13.3 Part to habit: brain = sleep duration, eyes = sleep consistency, neck_bolts = zone 4-5 minutes, heart = resting heart rate, lungs = VO2max, belly = body fat, wrist_veins = zone 1-3 minutes, arms = strength, legs = steps.
- 13.4 The old polygon regions (`MonsterRegions`) are removed once mask hit testing works.

### SM-14 Rim glow (always on)
- 14.1 For each mask, built once at load time: blur the mask, subtract the original, keep the outer ring. One cached glow bitmap per part; nothing is rebuilt in the draw loop.
- 14.2 Tint by state. Alive: cyan #4FE3FF, soft and steady, faint slow shimmer. Patched: amber #FFB547, slightly dimmer, slow pulse every 3 s. Failing: red #FF3B3B, irregular flicker like a failing wire, plus the existing sparks. Not enough data: faint dashed white outline, no glow.
- 14.3 Alive glows sit at about 35% opacity so failing parts stand out most.
- 14.4 Glows are drawn above the monster layers and below the bolt lightning, inside the figure transform, and the heart and lung glows scale with their layers.
- 14.5 Flicker never changes faster than 3 times a second (no strobing).

### SM-15 Tap spotlight
- 15.1 Hit testing uses mask alpha above 50% at the tapped canvas point. Priority: eyes, neck_bolts, wrist_veins, heart, lungs, belly, brain, arms, legs. Small parts (eyes, bolts, wrist) get a hit area of at least 48 dp.
- 15.2 On tap, over 250 ms everything except the chosen part dims to about 40% brightness, the part's glow rises to full strength with one bright pulse, and then its card opens. Tapping outside or closing the card fades back.
- 15.3 A light haptic tick on selection.

### SM-16 First-visit hint
- 16.1 The first time Trends is opened (flag `monster_hint_seen` in DataStore), the glow sweeps across all parts once, brain to legs, 120 ms apart, then the caption "Tap a part to see its habit." shows. It never repeats after that.

### SM-17 Rules
- 17.1 Reduced motion or battery saver: static glows in the state colours; no shimmer, pulse, flicker or sweep. Tap still dims and highlights, instantly. The hint caption still shows once.
- 17.2 Colour is never the only signal: the card and the TalkBack label always say alive, patched, failing or not enough data. Card text keeps 4.5:1.
- 17.3 No network code. Home, Breakdown, About, the portrait and the watch app are unchanged.

### SM-18 Tests
- Mask hit test at each part's anchor point; overlap priority (heart over lungs, wrist over arms); state to colour; first-visit flag; reduced motion; glow ring maths. Previews: all alive, all failing, mixed, one part selected, reduced motion.
