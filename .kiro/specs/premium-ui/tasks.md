# Hauntspan Premium UI â€” Tasks

| # | Task | Status |
|---|------|--------|
| 1 | Write spec: requirements, design, tasks | âœ… |
| 2 | Data: per-day columns, Room auto-migration 2 â†’ 3, 90-day sync | âœ… |
| 3 | Data: readers for daily sleep history (rolling SRI), daily exercise, daily lean mass, per-session HR | âœ… |
| 4 | Engine: `MetricSeries` (per-day series, card values, estimated VO2) | âœ… |
| 5 | Demo data: 90 days, all per-day columns, synthetic-days note | âœ… |
| 6 | Tests: series not flat, rolling sums, estimated VO2, demo 90 days | âœ… |
| 7 | Theme and parts: colours, type, glass card, state chip | âœ… |
| 8 | Stage: 3D numerals, plinth, reflection, shadow (cached bitmaps) | âœ… |
| 9 | Stage: spotlights, AGSL beams + fallback, dust, light pool, flicker wiring | âœ… |
| 10 | Stage: parallax with smoothed sensor, Demo tag, range and pace text | âœ… |
| 11 | Home: metric cards, ghost doctor card, first-run empty state | âœ… |
| 12 | Breakdown list + metric detail with chart | âœ… |
| 13 | Trends: age line with band, pace gauge, metric charts, night markers | âœ… |
| 14 | About: content, demo switch, watch access, version | âœ… |
| 15 | Remove top bar; wire app controls (demo, permission) | âœ… |
| 16 | Restyle ghost chat | âœ… |
| 17 | README with synthetic-days line | âœ… |
| 18 | Compile, run unit tests, fix failures (85 tests pass) | âœ… |
| 19 | Build APK (done) and check on the phone: look, 60 fps, shader on Android 13+, parallax feel (needs the user) | â¬œ |
| 20 | Frosted glass bottom bar (AC-7): Haze 0.7.3 backdrop blur, 62% near-black tint, 1 dp hairline, teal selected tab | âœ… |
| 21 | Glass fallbacks: 85% black scrim on Android 10â€“11, removed animations, battery saver | âœ… |
| 22 | Bottom space on every screen (bar height + inset), chat text box above the bar | âœ… |
| 23 | Contrast unit test (labels â‰¥ 4.5:1, both modes; lowest 5.1:1); licences in About | âœ… |
| 24 | Build, run tests (88 pass), log in BUILD_LOG.md | âœ… |
| 25 | Check on the real phone: scroll Home, Breakdown, Trends, demo on and off (needs the user) | â¬œ |
| 26 | Reference-matched icon-only glass bar (AC-8): 48 dp (compact), 4 columns, outlined/filled icons, press feedback | done |
| 27 | Pendant-lamp stage (AC-9): re-bake in Blender with one lamp and a red wall, single-lamp compositor, one flicker level | done |
| 28 | Heartbeat.kt: beat timing, haptic play, once per launch (AC-10) | done |
| 29 | Wire it into Home, add VIBRATE permission, unit test the timing | done |
| 30 | Check on the real phone (needs the user) | open |
| 31 | MetricFreshness.kt: days since data, stale rooms, web level; thresholds in Evidence.kt (AC-11) | done |
| 32 | Draw cobwebs on the age numbers in the stage, lit by the lamps; remove the card webs | done |
| 33 | Unit tests for the gap rule; build | done |
| 34 | Check cobwebs on the real phone (needs the user) | open |
| 35 | Spec change AC-12 written; plan approval pending | open |
| 36 | render_stage.py: pumpkin scene, candles, stone surface, light groups, grade, fog; preview of good night and bad night (needs the user) | open |
| 37 | Full bake in short chunks: static, pumpkin and digit crops per light group, contact shadow, reflection if glossy | open |
| 38 | pack_stage.py: desaturate, exact black, WebP, size check (about 2-3 MB), layer list in layout.json | open |
| 39 | Stage code: layer list, levitation, shadow response, candle flicker and snuffs, inner glow, dust; no motion when animations are off | open |
| 40 | Unit tests (bob, snuff floor, flash rate), build, remove lamp assets, README and BUILD_LOG | open |
| 41 | Check demo mode on the real phone (needs the user) | open |

