# Hauntspan Premium UI — Design

## Why fake the 3D in Compose

Filament or SceneView would add several MB and need 3D meshes of the digits. We have none, and only two digits are shown with a still camera. So the numerals are drawn as layered extrusion and cached.

1. Glyph outline from a system thin/light font (`Paint.getTextPath`) → Compose `Path`.
2. Extrusion: the path drawn about 30 times, stepped back and darker, plus a bevel stroke, then a brushed-metal front face. Drawn once into an `ImageBitmap` (cache key: text + size).
3. Reflection: the face flipped, softly blurred by offset copies and faded with a vertical mask. Cached in a second bitmap, clipped to the plinth top.
4. Shadow: blurred dark silhouette squashed onto the plinth, cached.
5. Per frame only: draw cached bitmaps, light-dependent highlights clipped to the glyph, the light pool, the beams, dust, ghosts, grain, vignette. Flicker is one number per lamp that scales beams, highlights, pool and reflection alpha together.

## Beams

- Android 13+: AGSL `RuntimeShader` with lamp position, aim point, level and time. It draws cone falloff, soft edges and dust sparkles from hash noise.
- Android 10 to 12: gradient cones (as before) plus drifting dots.
- Both: cone aimed at the numerals, pool on the plinth where the beams land.

## Parallax

Accelerometer, low-pass filtered, with a small dead zone and spring easing, so small hand shakes do not move the stage. Offsets are a few pixels, scaled by depth. Off when animations are removed or the screen is hidden.

## Data (approved change)

`HealthSnapshot` v3 adds: `sleepNightHours`, `sriRolling14`, `zonesLowMinDay`, `zonesHighMinDay`, `strengthMinDay`, `vo2RunDay`, `leanMassDay`. `sleepRhrBpm` and `stepsPerDay` were already per night/day. The existing model columns are untouched, so the age model is unchanged. Readers return raw values: `SleepReader.readHistory`, `ExerciseReader.readDaily`, `BodyCompositionReader.readDaily`, `HeartRateReader.readRange` (one read per sleep session). Sync reads 90 days.

## Engine (`MetricSeries.kt`)

`MetricSeriesBuilder.series` gives one value per day (rolling 7-day totals for zones and strength). `current` gives the card value and flags estimated VO2max (Jurca, no recent runs) or "model window value" for old rows without per-day history.

## Screens

Home (stage + cards), Breakdown, Metric detail, Trends, About, Ghost chat, Calibrating states, Probe (from About). The top bar is removed. Demo switch and Grant Access live in About, and Home shows them when nothing is connected.

## States

Good at or below −0.1 years (teal), okay up to +0.3 (amber), bad above (red-orange). Every state has a text label. Thresholds in `Evidence.kt`.
