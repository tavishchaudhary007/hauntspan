# Haunted Cards and Charts: requirements

One shared set of Halloween-styled stat cards, progress bars and charts for Trends, Breakdown and Requiem. The Halloween is in the details; numbers stay clean. Everything is drawn in code (Compose Canvas; AGSL with a Canvas fallback below API 33). No new image assets.

## Part 1: stat cards (HC-1)
- HC-1.1 Keep the layout of the current Breakdown card: small icon, all-caps coloured label, grey sub-line, big number on the right, chevron. Same data, same tap.
- HC-1.2 Surface: faint procedural stone grain (noise at 4 to 6% over the card colour), generated once and cached.
- HC-1.3 Edge: 1 dp inner glow in the state colour. Alive = `Premium.Good` (cyan), Patched = `Premium.Okay` (amber), Failing = `Premium.Bad` (red). State comes from `MetricState.forYears` (thresholds `Evidence.STATE_GOOD_MAX_YEARS` / `STATE_BAD_MIN_YEARS`).
- HC-1.4 Icons are ImageVectors: skull hourglass (sleep duration), candle (sleep consistency), moon (rest, resting HR), bat (activity). The rest are mapped in design.md.
- HC-1.5 The number is plain, sharp and full contrast, with only a faint ember glow (warm shadow, 4 dp blur, 20% opacity). Never textured or distorted.

## Part 2: progress bars (HC-2)
- HC-2.1 Track: dark glass (deep plum, subtle top highlight) with one hairline jagged crack, seeded per bar so it never changes.
- HC-2.2 Fill: potion liquid in the bar's colour, gentle wavy top edge, a few small bubbles rising slowly. Shimmer at most 30 fps; paused when off screen.
- HC-2.3 The value label stays outside the liquid and fully readable.

## Part 3: charts (HC-3)
- HC-3.1 Range bars coloured by heart-rate zone: 1 grey-blue, 2 cyan, 3 green, 4 amber, 5 red.
- HC-3.2 The top 3 peaks get a tiny animated candle-flame tip.
- HC-3.3 Gridlines are faint cobweb dashes (dashed, slight sag between ticks), 15% opacity.
- HC-3.4 A point that jumps above the local average by the spike threshold gets a small ghost marker above its bar.
- HC-3.5 Axis labels stay plain.

## Part 4: touch to scrub, every chart (HC-4)
- HC-4.1 Drag, or long-press then drag: a lantern line (thin vertical line, warm glow at the top) follows the finger and snaps to the nearest data point.
- HC-4.2 Tooltip shows time and value; for HR also min to max and zone. It stays inside the chart and flips side near the edges.
- HC-4.3 Everything except the selected point dims to 40%.
- HC-4.4 One light haptic tick each time the snapped point changes, never per pixel.
- HC-4.5 On release, lantern and tooltip fade out over 200 ms.
- HC-4.6 Scrubbing never fights vertical scroll: it starts only after horizontal movement or a long-press.

## Accessibility (HC-5)
- HC-5.1 TalkBack: each chart exposes its points as custom actions or focusable nodes, e.g. "7:42 am, 132 beats per minute, zone 4". Cards read label, value and state.
- HC-5.2 Text contrast at least 4.5:1 on its background.

## Shared package and rules (HC-6)
- HC-6.1 One package `ui/haunted`: HauntedStatCard, PotionProgressBar, HauntedRangeChart, HauntedLineChart, ScrubController, HauntedPalette.
- HC-6.2 Replace the current cards, bars and charts on Trends, Breakdown and Requiem. Same data, same navigation.
- HC-6.3 Reduced motion and battery saver: no shimmer, bubbles or flame flicker. Scrubbing still works, without the fade.
- HC-6.4 No network code. Breakdown: only cards, bars and charts change, not the portrait. Home, About and the watch app are untouched.
- HC-6.5 Frame time under 16 ms on a mid-range phone; textures cached.

## Tests and previews (HC-7)
- Unit: zone colour mapping, spike detection, nearest-point snapping, tooltip edge flipping, state colour from thresholds.
- Previews: each component in Alive, Patched and Failing; reduced motion; a scrubbing state with the tooltip.
