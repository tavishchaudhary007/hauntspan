# Haunted Cards and Charts: design

## What exists today (read from the code)
| Piece | Where | Becomes |
|---|---|---|
| Breakdown metric card | `ui/breakdown/BreakdownScreen.kt` `MetricBreakdownCard` (on `GlassCard`) | `HauntedStatCard` |
| Breakdown position bar | same file, `MetricBar` (unhealthy to healthy gradient, target tick) | `PotionProgressBar` |
| Line chart per metric | `ui/components/Charts.kt` `MetricLineChart` | `HauntedLineChart` |
| Age band chart | `Charts.kt` `AgeBandChart` | `HauntedLineChart` with a band |
| Trends cards | `ui/trends/TrendsScreen.kt` (`GlassCard` wrappers) | `HauntedStatCard` / chart hosts |
| Requiem card | `ui/trends/requiem/RequiemV2Card.kt` | stat-card surface only |

`GlassCard`, `StateChip`, `TagChip` stay for every other screen.

## Package `ui/haunted`
- `HauntedPalette.kt`: state colours (from `Premium`), zone colours, plum track colours, ember and candle colours, contrast helper. Pure `zoneColor(zone)` and `stateColor(MetricState)`.
- `HeartZones.kt` (pure): zone from % of heart-rate reserve; spike detection.
- `ScrubController.kt`: pure maths (`nearestIndex`, `tooltipX`) plus a Modifier `scrubbable(...)` built on `awaitPointerEventScope` that claims the gesture only after horizontal slop or a long-press, plus the snapped-index state and haptic on change.
- `Textures.kt`: stone grain bitmap (seeded noise, built once per size, cached in a `remember` keyed by size).
- `Glyphs.kt`: ImageVectors skull hourglass, candle, moon, bat, plus the rest of the map.
- `HauntedStatCard.kt`, `PotionProgressBar.kt`, `HauntedRangeChart.kt`, `HauntedLineChart.kt`, previews.

## Decisions
- **Icon map** (metric to glyph): sleep duration = skull hourglass; sleep consistency = candle; resting HR = moon; VO2 max = bat; steps = bat; HR zones low/high = bat; strength = skull hourglass is not used (muscle uses a bone-cross glyph); lean mass = bone-cross; Requiem = candle. Final map is kept in `Glyphs.kt`.
- **Zones**: the app has only two boundaries today, 40% and 80% of heart-rate reserve (`ExerciseReader`: zones 1-3 from 40%, zones 4-5 from 80%). The five zones keep both and split the rest evenly: Z1 40-53%, Z2 53-67%, Z3 67-80%, Z4 80-90%, Z5 90% and above; below 40% is shown as zone 1 grey-blue. `HeartZones.zone(hr, rhr, hrMax)` uses `(hr - rhr) / max(20, hrMax - rhr)`.
- **Spike**: a point whose value is at least `max(15 bpm, 20%)` above the mean of the 5 points before it. Spec constant `SPIKE_ABS = 15`, `SPIKE_REL = 0.20`.
- **Peaks**: the 3 highest maxima; ties keep the earliest.
- **Potion fill**: the bar shows the same 0 to 1 position `MetricInfo.barPosition` already gives, left to right; the target tick stays.
- **Animation**: one `withInfiniteAnimationFrameMillis` clock per chart, throttled to 30 fps, running only while RESUMED and on screen (`onGloballyPositioned` visibility), and stopped in reduced motion or battery saver (reuse `rememberMonsterStill()`).
- **Texture cost**: grain bitmap 128 px, tiled with `ShaderBrush`; crack path and bubbles precomputed per bar from a seed (the metric key hash).
- **AGSL**: used only for the grain on API 33+; below it the same noise is a tiled bitmap. If that costs frame time it stays bitmap only.
- **Scrub**: lantern line, glow and tooltip are drawn in the chart's Canvas; dimming is an alpha multiplier of 0.4 on everything but the selected point. Fade-out is a 200 ms `Animatable`.
- **Accessibility**: `semantics { customActions }` per point on a focusable chart node, plus the existing summary description.

## Open points (need a ruling before coding)
1. **HR range chart and "Workout heart rate":** the app has no per-workout heart-rate chart. Where should `HauntedRangeChart` appear? Proposed: Breakdown/Trends detail for resting HR (daily min to max) and the Requiem night's heart-rate line. A real workout chart would need new data reading, which is out of scope.
2. **"Average Rest" and "Muscle breakdown":** these are from your reference screens, not this app. Proposed: apply the card to every Breakdown metric card and the bar to every Breakdown bar (muscle and strength metrics included).
3. **Zone split** as above (thirds between 40% and 80%, then 90%).
