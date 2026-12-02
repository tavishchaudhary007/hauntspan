# Design

## RQ-1 Screen and doorway
- Route `requiem` in `NavGraph`. `RequiemScreen` (ui/trends/requiem) owns a `RequiemV2ViewModel` scoped to its
  back-stack entry, so leaving the route clears the ViewModel, which stops playback and closes the Worker
  socket (`onCleared -> stop()`), and a `DisposableEffect` stops it on dispose as well.
- `RequiemDoorway` on Trends: fixed 72 dp, phonograph glyph drawn in Canvas, title, resting HR in tabular
  figures with a fixed-width slot, chevron. It reads the resting HR from a light `RequiemDoorwayViewModel`
  (same source as the screen) so Trends does not create the player ViewModel.
- Trends' `rememberScrollState()` is saveable; the Navigation back-stack entry keeps it, so Back lands on the
  same spot.

## RQ-2 Heart to music
Pure code in `shared/.../core/night/HeartMusic.kt` (unit tested):
- `HeartSeries.downsample(points, bucketMs = 10_000)`: bucket means, gaps carried forward.
- `HeartStats.of(series, age)`: resting (10th percentile), peak, mean, zone 4-5 share (HR >= rest + 0.8 x
  (Tanaka max - rest)), hrv = null.
- `PulseGrid.beats(series, pieceSec = 120)`: piece time `t` maps to series index `t / piece x (n - 1)`
  (linear interpolation); beats at t0 = 0, t(k+1) = t(k) + 60 / hr(t(k)). Returns `DoubleArray` of seconds.
- `HeartScoreMapper.map(series, stats, genre, haunt)`: 15 windows of 8 s, sent 2.5 s early, bpm =
  clamp(resting, 60, 140) on every update (Lyria ignores an unchanged bpm), density and brightness from the
  window mean vs resting (smoothed 0.6/0.4), tension prompt "tense, urgent, driving pulse" with weight
  0.2 + 0.4 x zone share when the share > 0, a "dark, low, heavy" layer when hrv is low (inactive: no HRV).
  The genre at 1.0, the haunt layer at 0.2, and the heartbeat prompt (feel from the window mean) at 0.35..0.6.

On the phone:
- `PulseSynth` (requiem/v2): renders one lub-dub (two damped sine thumps, 55 Hz and 48 Hz, 70 ms and 60 ms,
  the second 180 ms later at 0.6x) into a reusable float buffer, and `PulseMixer` adds the beats that fall in
  each PCM chunk to that chunk (music x 0.8, pulse peak 0.5 = -6 dBFS, x 0.84 with haunt, hard clip). It runs
  on the audio executor, never Main.
- Live: `LiveRequiem` mixes each Lyria chunk before AudioTrack and the AAC recorder, so the cached replay has the
  pulse too. Offline fallback: the organ PCM gets the same mix before playback. Replays play the cache.
- `BeatClock`: a plain object with the beat array and a `positionSec()` supplier; the scene reads it once per
  frame and draws a pulse on the heartbeat line for 220 ms after each beat.

## RQ-3 Lag: findings and fixes
Findings (code reading; no profiler session was possible on this PC, see tasks):
1. `drawRequiemScene` rebuilt the 200-point curve, spike markers and labels every frame (fixed earlier) and still
   allocates per frame: two `Path`s, a `DateTimeFormatter`, `ZoneId`, hour-tick `ZonedDateTime`s and their
   strings, ghost label `Paint`s, the ghost `Path`, phonograph `Path`s.
2. The card wrote two Compose states every frame (`progress`, `timeSec`) from a `withFrameNanos` loop and called
   `vm.progress()`, which can write `_mode` / `_ended` StateFlows from the frame loop.
3. The haptics loop called `vm.hrAt()` with a linear scan of all samples on Main each beat.
4. The share-video export ran in `viewModelScope` with a progress StateFlow; it posts frames in real time for
   120 s and held the screen's ViewModel.
5. Audio: receive on OkHttp's thread, mix/encode/write on one executor (good), AudioTrack buffer 1 s.
Fixes: scene objects cached in `SceneCache` (Paths reused with `rewind()`, Paints, tick list, label strings);
one `frameMs` long state drives the Canvas draw only (draw-phase read, no recomposition); `progress()` is
pure and the end-of-piece check moves to the phase callbacks; HR lookup by binary search; AudioTrack buffer
2 s; frame loop capped at 60 fps (30 fps on battery saver) inside `repeatOnLifecycle(RESUMED)`; export moved to
`RequiemExportWorker` (WorkManager, foreground notification with progress).

## RQ-4 Sparks
`lightning()` is already drawn before the base. Spark and arc origins move 5 canvas px from each bolt tip
toward the neck centre line (`MonsterSparks.origins(anchors)`), which lies inside the opaque base. Reduced
motion: a faint radial glow at each origin, no arcs or sparks. `MonsterSparksTest` loads `monster_base.png`
and checks both origins sit on opaque pixels (alpha >= 250).

## RQ-5 Layout shifts found and fixed
| Screen | Shift | Fix |
|---|---|---|
| Trends | "Last night's heart" card appeared after the night loaded and pushed every card below it down | Card always takes its final height; a skeleton of the same size shows while loading; hidden only when there is no night (then a fixed-height "no night" line) |
| Trends | Requiem card changed height between loading, needs-access, ready and playing states | Replaced by the fixed-height doorway |
| Trends | Monster section height depended on the decoded layers | Already fixed size (stage box from the width); confirmed |
| Home | The range and pace line under the pumpkin appeared after the result loaded | A blank line of the same style is reserved |
| Home | Age, range and pace numbers changed width | Tabular figures |
| Ghost Doctor | Messages had no keys, so inserting older visits at the top re-laid out every row | Stable keys and contentType |
| Ghost Doctor | The input box dipped when the keyboard closed | Bottom padding = max(keyboard inset, bar) (done in the previous change) |
| Future Self | Capture hint changed between one and two lines and resized the camera frame | Fixed two-line box (previous change) |
| Future Self | Call timer and ages changed width each second | Tabular figures |
| Heart in a Jar | The bpm number changed width while measuring | Tabular figures |
| Requiem | Status note appeared under the buttons and pushed the disclosure down | Fixed-height note slot |
Checked with no change needed: Breakdown (spinner then cards below the portrait; nothing above moves; the
portrait has a fixed aspect), About (static), fonts (both already bundled in res/font, no downloadable fonts),
Home stage (fixed share of the page height).

## Tests
- `HeartMusicTest` (beats vs series within 20 ms, bpm clamp, stats to density, brightness and weights).
- `MonsterSparksTest`.
- `NoShiftTest` (Robolectric + Compose UI test): the Trends doorway and the night-heart card measure the same
  before and after data; the Requiem content's main boxes keep their bounds between stopped and playing.
- Macrobenchmark module `:benchmark` with `RequiemBenchmark` and a `BaselineProfileGenerator` for Trends and
  Requiem. They need a phone to run.
