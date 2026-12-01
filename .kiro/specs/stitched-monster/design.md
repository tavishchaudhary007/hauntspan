# Stitched Monster (Trends): design (v2, painted art)

## Files
- `res/drawable-nodpi/stitched_monster.png`: the art (831 x 1296).
- `ui/trends/monster/MonsterModel.kt` (pure, from v1): `BodyPart`, `PartState`, `MonsterStates`
  (thresholds), `PartReading`, `MonsterModel.readings(...)`, TalkBack text.
- `ui/trends/monster/MonsterRegions.kt` (pure): the region polygons (normalised), front-to-back
  order, `hitTest`, bounds. The single place to tune regions.
- `ui/trends/monster/StitchedMonster.kt`: decode, draw (art, per-region state, effects, edge fade,
  debug overlay), taps, TalkBack nodes, card, caption, previews.
- `tools/monster_regions_overlay.py`: draws the polygons from `MonsterRegions.kt` over the art
  (`build/stage/monster_regions.png`) for tuning.
- v1's `MonsterGeometry.kt` (hand-drawn body) is removed.

## Data flow
```
BreakdownViewModel -> AgeResult + snapshots + age -> MonsterModel.readings (state per part)
  -> StitchedMonster: art + regions; tap -> MonsterRegions.hitTest -> card -> onOpenMetric(key)
```

## Decode
`BitmapFactory` with `inSampleSize` to the nearest power of two above the display width, then one
`createScaledBitmap` to the exact width (aspect kept). Done once per width, off the main thread
(`produceState`), as an `ImageBitmap`.

## Drawing (`drawWithCache`, once per size: paths, colour filters, brushes, stitch points)
1. Art, full colour.
2. Per part, in its state: `clipPath(region)` then the art again with a `ColorFilter.colorMatrix`:
   patched saturation 0.5; failing saturation 0 and x0.8 brightness. Lungs clip = lungs minus heart
   (`Path.combine(Difference)`), built once. Alive and no-data parts are left as they are.
3. Effects (below). Alive glow: a radial gradient at the region centre, additive (Plus), low alpha.
4. Stitch marks along region edges, sampled once every ~14 px: patched every 3rd point a loose
   slanted thread; failing every 2nd point a split pair; no data a dashed outline (PathEffect).
5. Edge fade: the whole layer is drawn offscreen and multiplied (DstIn) by a vertical and a
   horizontal gradient mask, 0 at the edges to 1 inside 12% from each side, so the purple edges
   melt into the backdrop.
6. Debug overlay (toggle): every region outlined in its own colour with its name.

## Effects
| Part | Alive | Patched | Failing |
|---|---|---|---|
| Heart | red glow, beat every 1.2 s | half strength | dim stutter: two quick, long gap (2.6 s) |
| Lungs | brightness +6% breathing, 4 s | +3% | none |
| Neck bolts | blue zig-zag arcs near each bolt, flicker under 3/s | dim arcs | dark overlay |
| Wrist veins | blue glow pulse, 1.1 s | weaker | faded (dark overlay) |
| Brain | soft pink glow | weaker | grey flicker (alpha steps every 0.4 s) |
| Eyes | a glint dot twinkling every 3 s | weaker | dim overlay |
| Arms, legs | faint gold seam glow along the edge | loose threads | dangling threads, sparks |
Sparks (failing): a small zig-zag at one edge point, 150 ms, once every 2.5 s per part.

## Interaction
Tap px -> picture px -> `hitTest` with 24 dp minimum radius (so 48 dp targets; bolts and eyes are
small and fall back to nearest-region). TalkBack: one invisible node per part over its bounds,
grown to 48 dp, semantics only (taps still reach the hit test). Debug overlay: long-press the
monster in debug builds.

## Still and clock
Same as v1: one continuous clock under `repeatOnLifecycle(RESUMED)`; still with animations off or
battery saver (t fixed, no sparks).

## v3: layered art (replaces the v2 single image and edge fade)
- `MonsterAnchors.kt` (pure, Gson): parses `assets/monster_anchors.json`; derives decode crops from
  the anchors by fractions of their size (heart box +12%, lungs +8%, eyelids 2x the patch radius
  around both eyes, shadow feet range +15% and 4% of the height above the ground line).
- `MonsterMotion.kt` (pure): one clock `t` (ms, Long). bpm clamp; lub-dub (bumps at 6% and 22% of
  the beat); failing stutter by beat number (missed or hurried beats); breathing rates and sizes;
  a precomputed seeded blink table (64 blinks, 3-7 s gaps, 20% doubles) and blink timing (75/0/75 ms,
  failing 160/380/220 ms); idle: breathing rise + skew drift + settle (v4, no rotation); shadow width +-2%; lightning slots (64 slots of
  80-120 ms), arc strength per state, rare dying spark; midpoint displacement into a caller's
  buffer with an allocation-free xorshift PRNG.
- `decodeMonsterLayers`: base decoded with a power-of-two sample then scaled to the width; overlays
  with `BitmapRegionDecoder` inside their crops, scaled by the same factor.
- `MonsterPaint` draw: shadow (scaleX only, around the feet); then one idle transform (scaleY + skew about the ground line, a preallocated Matrix):
  base, region filters (not heart/lungs, which their layers carry), lungs layer scaled around its
  pivot (+ a Plus copy for the lift), heart layer scaled around its pivot, heart glow (Plus), eyelids
  at blink alpha, lightning (3 line passes: 7 dp cyan 12%, 3.5 dp cyan 30%, 1.3 dp core 95%) and tip
  sparks; then veins/brain touches, seams, selection and debug overlay.
- Lightning buffer and spark scratch arrays are preallocated; the path is refilled only when the
  slot changes.
- Tap: undo the current skew about the ground line (the 0.6% rise is ignored), then `MonsterRegions.hitTest`.

## v5: exact masks, rim glow, spotlight

Files (package `com.watchage.ui.trends.monster`):
- `MonsterMasks.kt` (pure Kotlin): `MaskGrid` (alpha bytes over a bbox), `MonsterMasks.PRIORITY`, `hitTest(x, y, minRadius)`, `ring(...)` (box blur minus the original, outer ring only), `edgeSamples(...)` (stitch points and tangents from the mask edge).
- `MonsterGlow.kt` (pure Kotlin): state colours, glow alpha per state and time (shimmer, 3 s pulse, capped flicker), spotlight easing `SelectionFade`, first-visit sweep timing, `FirstVisit` flag rule.
- `MonsterAnchors.kt`: parses `part_masks`.
- `StitchedMonster.kt`: decodes masks once (crop by bbox), builds glow bitmaps and state patches at load, draws glows between the heart/eyelids and the lightning, spotlight, hint, haptic.
- `MonsterRegions.kt`: deleted.

Draw order inside the idle transform: shadow (outside), base, per-part state patch, lungs, heart, heart glow, eyelids, rim glows, spotlight dim, lightning, other touches, seams.

Region states use a cached patch per part: the base crop filtered (grey or 50% saturation) then masked with DstIn by the part mask, so the rest of the picture is untouched. It is rebuilt only when a part's state changes.

Spotlight: one layer holding a black copy of the figure at about 60%, with the chosen mask cut out (DstOut). Other parts' glows fade with it.

Hit testing runs in canvas pixels after the idle skew is undone. Alpha above 127 wins by priority; otherwise the nearest opaque pixel of a small part within the 48 dp radius.

## v5 tasks: see tasks.md (21-27)
