# Haunted House Stage — Requirements

> Source: SPEC.pdf Section 8.4 (bad sleep → flickering lights; night HR spikes / high sleeping RHR → ghosts; good workout → sunrise) plus the dashboard redesign request. Section 8 overrides earlier sections.
> Scope: dashboard UI, plus the night-signal events (engine) that feed the ghosts. The ghost doctor logic, age model maths and metrics are unchanged.
> Inspired by the mood of a horror film. No images, music or assets from it.

## AC-1 Layout

- [ ] The equivalent age is large and dead centre of the first screen. The likely range is small text under it.
- [ ] Lots of dark empty space above the number.
- [ ] The rooms grid, pace, age edit and Ghost Doctor buttons sit below the first screen (scroll down).
- [ ] The camera never moves. Only the lights and ghosts move.

## AC-2 Lamps

- [ ] Two old lamps in the top-left and top-right corners.
- [ ] Each casts a soft cone angled down so the two beams meet on the age.
- [ ] Bad sleep last night: the lamps flicker, irregularly, with brief near-blackouts, out of sync with each other.
- [ ] Good sleep: steady and warm.
- [ ] Bad sleep uses the engine's own sleep curves on last night (duration or consistency adds more than 0.3 years).

## AC-3 Ghosts

- [ ] White, translucent (20 to 40% opacity), soft-edged ghosts drift slowly around the screen.
- [ ] They appear only when a night had heart-rate spikes or the sleeping RHR was high (above 68 bpm). None otherwise.
- [ ] More flagged nights = more ghosts, at most 5.
- [ ] Slow floaty wandering. Every so often a ghost freezes completely, then darts to a new spot.
- [ ] Ghosts pass behind the age number and fade a little inside a beam.
- [ ] Tapping a ghost shows one line: a notable event, for example "HR spike 2-3 AM on 3 nights" or "Heart rested high on 4 of 7 nights".

## AC-4 Night signals (engine)

- [ ] `HeartRateReader` returns only raw timestamped readings. The engine finds the spikes.
- [ ] Spike rule is the old one: a sleeping reading above max(85 bpm, the night's lowest 5-min mean + 25 bpm), at least 3 such readings. Spike episodes more than 30 min apart count separately.
- [ ] Hours are in the phone's local time. A night belongs to the evening it started (02:00 on the 5th counts for the night of the 4th).
- [ ] The last 7 nights are grouped by hour: "HR spike 2-3 AM on 3 nights". A high sleeping RHR gives "Heart rested high on 4 of 7 nights".
- [ ] These strings are added to `notableEvents`, so the ghost doctor summary, the chat and the ghost tap text all read the same events.
- [ ] Stored in two new nullable `HealthSnapshot` columns with a Room auto-migration 1 → 2. The cache, setup and past ages are kept.

## AC-5 Mood

- [ ] Near-black background with soft gradients of darkness, never flat black.
- [ ] Desaturated: cold cyan-blue shadows, warm orange lamps.
- [ ] Very faint film grain and a slight vignette.
- [ ] The sunrise for a good workout still works in the new look.

## AC-6 Technical

- [ ] Jetpack Compose Canvas only. No heavy libraries.
- [ ] About 30 fps, light on a mid-range phone.
- [ ] Animation stops when the screen is not visible.
- [ ] With system animations removed: static lamps and still ghosts.
- [ ] The age number is always readable, also mid-flicker.
- [ ] Demo mode shows flickering lamps and ghosts (demo sample has a bad last night, spike hours and high-RHR nights).

## AC-7 Tests

- [ ] Unit tests: spike detection, local time, evening keying, grouping text, bad-sleep rule, demo triggers.
- [ ] Unit tests: lamp flicker is uneven and out of sync; ghosts stay on screen, freeze fully, then dart.
