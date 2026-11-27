# Hauntspan Premium UI — Requirements

> Source: SPEC.pdf Section 8 (nine metrics, haunted house, ghost doctor, demo mode) plus the premium redesign request.
> Unchanged: the data pipeline's meaning, the metrics, the age model, the ghost doctor logic, and the triggers for lights, ghosts and sunrise.
> Allowed data changes (approved): one stored value per day or night for the charts.
> Inspiration only: a premium car app, a wearable app and a horror film. No logos, fonts, images or assets from any of them.

## AC-1 Data for charts (no flat charts)

- [ ] Stored per day or night: sleep hours, sleeping RHR (lowest 5-min mean), steps, rolling 14-day SRI, daily zone minutes (1-3 and 4-5), daily strength minutes, VO2max from that day's runs, lean mass that day.
- [ ] Zone and strength charts show a rolling 7-day total. Sleep consistency charts the rolling 14-day SRI.
- [ ] "Not enough history" appears only when the data is really missing.
- [ ] Room auto-migration (v2 → v3) keeps the cache, setup and past ages.
- [ ] Sync reads 90 days.

## AC-2 Home: top half (the stage)

- [ ] The age is a 3D object: thick extruded numerals, bevelled edges, brushed dark metal or smoked glass look.
- [ ] It stands on a round, glossy black plinth with a soft, blurred, fading reflection of the numerals.
- [ ] Two spotlights with a visible source, soft beams with floating dust, light falloff, and a lit pool on the plinth. The numerals catch highlights and cast a soft shadow.
- [ ] Bad last night: the flicker hits the beams, numeral highlights, light pool and reflection together.
- [ ] Ghosts exactly as before (look, motion, count, triggers, tap line).
- [ ] Likely range and pace in small text under the plinth. Sunrise still works.
- [ ] Slow parallax on phone tilt, smoothed so it does not jitter.
- [ ] A small "Demo" tag on the stage while demo mode is on.

## AC-3 Home: bottom half

- [ ] Compact cards for all nine metrics: value, years added or removed, colour state with a text label, and room name.
- [ ] A ghost doctor card with one line (the top notable event), a Consult button (existing weekly call) and a button for the chat.
- [ ] A small line to edit your age.

## AC-4 First run

- [ ] If permission is not granted and demo mode is off, Home shows a clean empty stage with a Grant Access button and a "Try demo mode" button.

## AC-5 Breakdown, detail, Trends, About

- [ ] Breakdown: one card per metric, sorted by years added. Big value, healthy-to-unhealthy bar, years, one plain line. Missing or estimated metrics are marked.
- [ ] Metric detail: 30-day chart, target line, what data it used.
- [ ] Trends: weekly age line with the likely range as a soft band, a pace gauge, selectable metric charts (7, 30, 90 days), small icons for nights with ghosts or flickering lights.
- [ ] About: calm settings-style page: what Hauntspan is, how the age is worked out, risk estimate not a medical test, rough for under-30s, what leaves the phone, sources, demo switch, watch access, app version, a line that the older demo days are synthetic.
- [ ] README has the same synthetic-days line.

## AC-6 Technical

- [ ] Compose only. The 3D age is faked with layered extrusion, gradients and cached bitmaps (no Filament or SceneView).
- [ ] Beams use an AGSL `RuntimeShader` on Android 13+, a gradient-and-dots fallback on Android 10 to 12.
- [ ] Target 60 fps. Animation stops when off-screen. Respects "remove animations".
- [ ] The age is readable at all times, also mid-flicker. Text contrast is accessible.
- [ ] Demo mode shows flicker, ghosts, sunrise and fills every page.

## AC-7 Frosted glass bottom navigation bar

> Mood inspired by a see-through video-app navigation bar. No icons, fonts or assets from it.
> Unchanged: ghosts, baked stage, lamps, flicker, sunrise, dust, triggers, age model, ghost doctor code.

- [ ] The bar floats over the content. Every page scrolls behind it.
- [ ] Backdrop blur: what is behind the bar is blurred (not the bar itself), with the Haze library (dev.chrisbanes.haze, Apache-2.0).
- [ ] Haze version: 2.1.0 is the latest stable, but it needs Kotlin 2.4 and Compose 1.12. This app is on Kotlin 2.0.21 and Compose 1.6.7, so it uses **0.7.3**, the newest release that supports Compose 1.6. Upgrading the toolchain is out of scope.
- [ ] Tint: near-black at 62% over the blur, and a 1 dp top hairline at 10% white. No rounded corners, no sheen.
- [ ] Icons with small labels in the thin system sans-serif. Selected tab: teal on icon and label. Others: soft grey.
- [ ] Edge-to-edge: the bar sits above the system navigation inset and its glass runs under it.
- [ ] Fallback scrim (no blur, solid black at 85%) on Android 10 and 11, when system animations are removed, and when battery saver is on. The bar switches as soon as battery saver changes, and the animation setting is re-read when the app returns to the front.
- [ ] Every screen has bottom space equal to the bar height plus the inset, so the last card scrolls fully above the bar. The chat's text box stays above the bar.
- [ ] The bar never covers the stage's age or the likely-range text.
- [ ] Labels have at least 4.5:1 contrast in both modes (unit-tested against the worst page colours that can sit behind the bar).
- [ ] Haze and Inter are listed with their licences in About.
- [ ] Checked on the real phone: scrolling Home, Breakdown and Trends, demo mode on and off.
- [ ] Build passes, existing tests pass, change logged in docs/BUILD_LOG.md.

## AC-8 Bottom bar, reference-matched (supersedes the look parts of AC-7)

- [ ] Fixed to the bottom, full width, no rounded corners, no pill. Row height 48 dp (compact) plus the system inset. 4 equal columns (Home, Breakdown, Trends, About).
- [ ] Icon-only, 24 dp icon box, centred in the column. No labels; each tab keeps a content description. Tap target is the full column, at least 48 dp tall.
- [ ] Glass: near-black (15,15,15) at 60%, backdrop blur 20 dp (Haze), 1 dp top hairline at 8% white. No heavy shadow.
- [ ] Inactive: outlined icon at 70% white. Active: filled icon at 100% white. 150 ms colour change. Press: scale 0.92 and opacity change over 120 ms, no ripple or pill.
- [ ] Active tab follows the route. Fallbacks, bottom padding and contrast rules from AC-7 still apply.
- [ ] Not possible with Haze 0.7.3 or the material icon set: saturate(180%) and a 1.75 px stroke. Outlined and filled Material icons are used instead.

## AC-9 Pendant-lamp stage (replaces the two corner lamps and the plinth)

- [ ] One pendant lamp with a dome shade hangs from the top centre. Its cone of warm light falls on a worn red wall and on the age painted on it in chipped off-white. The wall fades to black at the edges.
- [ ] The light is ray-traced in Blender (Cycles) and blended at runtime. One lamp image, drawn times one flicker level, same irregular flicker as before.
- [ ] Digits sit close together. Ghosts, dust, sunrise (a faint glow on the wall around the number), tilt and every trigger are unchanged.

## AC-10 Heartbeat on open
- AC-10.1 When Home opens, the phone plays 4 haptic "lub-dub" beats at last night's sleeping resting heart rate (the newest stored night with a value).
- AC-10.2 It plays once per app launch. Switching tabs does not repeat it.
- AC-10.3 The beat period is 60000 / bpm ms, with bpm clamped to 40-120. The lub is stronger than the dub.
- AC-10.4 No stored sleeping resting heart rate means no heartbeat. First run (no data) means no heartbeat.
- AC-10.5 It stays silent when the phone has no vibrator or touch feedback is turned off. It still plays when system animations are removed.
- AC-10.6 Only the VIBRATE permission is added. The stage, ghosts, data layer, age model and ghost doctor are unchanged.

## AC-11 Cobwebs on the age numbers
- AC-11.1 A room is stale when its metric has had no new reading for 3 or more days. VO2max and lean mass (runs and body scans, naturally days apart) wait 14 days.
- AC-11.2 The gap is measured from the newest real daily reading of that metric (a reading of 0 counts), not from a rolling total. A metric that never had data is not stale.
- AC-11.3 Stale rooms draw cobwebs on the age numbers: a web in each top outer corner of the digits. 1 stale room gives a small web. 4 or more give the full web, and from 60% strength a few strands sag between the digits.
- AC-11.4 The webs look irregular: uneven spokes, threads of different thickness that sag, torn gaps, dust clumps and a few glints. They are lit by the lamps, so they follow the flicker and vanish in a blackout.
- AC-11.5 "Today" is the phone's date. In demo mode it is the newest sample day. First run (no data) shows no webs.
- AC-11.6 Demo mode: strength and zone-minute daily values are blank for the last 5 sample days, so two rooms are stale. The age model does not read those fields, so the demo age is unchanged.
- AC-11.7 The room cards have no webs. Ghosts, lamps, flicker, data layer, age model and ghost doctor are unchanged.
## AC-12 Levitating pumpkin stage (replaces the two corner lamps and the plinth)
- AC-12.1 Pure black (#000000) background. A photoreal, slightly rotting carved pumpkin sits centred, floating just above an old dark stone surface.
- AC-12.2 The age is carved into the pumpkin's face as two digits, glowing from a faint light inside. Digits 0-9 exist for the left and right slot, so any age shows.
- AC-12.3 Two candles stand on the surface, one left and one right of the pumpkin. They light its skin and the surface.
- AC-12.4 Grade: cold cyan-black shadows, about 30% desaturation (done in the bake), patchy low fog, plenty of black headroom. Procedural materials only, no downloaded assets.
- AC-12.5 Blender Cycles bakes layers per light group (left candle, right candle, inner glow). Layers: static (surface and both candles), pumpkin alone with alpha plus digit crops, contact shadow, and a reflection only if the surface is glossy.
- AC-12.6 Levitation: the pumpkin layer moves 6-10 dp up and down, eased sine, period 4-6 s, with a little irregularity. The shadow stays put, and gets lighter and wider as the pumpkin rises. A reflection, if any, moves the other way.
- AC-12.7 Flicker reuses the lamp logic: left candle = left lamp level, right candle = right lamp level. Good sleep is steady and warm. A bad night is irregular and out of sync, with rare 0.5 s snuffs that keep a 3-5% floor. The inner glow follows the average of both candles.
- AC-12.8 Dust motes stay live, with brightness tied to the candles.
- AC-12.9 Animations removed: no bob, no flicker. No more than 3 flashes a second.
- AC-12.10 The scene is built from named layers in a list, so more elements can be added later. The lamp assets are removed once the pumpkin works.
- AC-12.11 Ghosts, triggers, age model, cards, navbar and ghost doctor are unchanged. Stage images total about 2-3 MB WebP.
