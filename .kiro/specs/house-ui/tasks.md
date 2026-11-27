# Haunted House Stage — Tasks

| # | Task | Status |
|---|------|--------|
| 1 | Write spec: requirements, design, tasks | ✅ |
| 2 | Export Room schema v1 (`app/schemas/.../1.json`) before changing the entity | ✅ |
| 3 | Evidence.kt: `NIGHT_*`, `HIGH_SLEEP_RHR_BPM`, `BAD_SLEEP_YEARS_THRESHOLD`, `GHOST_MAX_COUNT` | ✅ |
| 4 | Engine: `NightSpikes` (spike hours, local time, evening keying) | ✅ |
| 5 | Engine: `NightSignals` (grouping, events, flagged nights, bad sleep) | ✅ |
| 6 | AgeModel: add night events to `notableEvents` | ✅ |
| 7 | Reader: return raw readings only; expose sleep sessions | ✅ |
| 8 | `HealthSnapshot` columns + `AutoMigration(1, 2)`; repository stores them | ✅ |
| 9 | Demo data: bad last night, spike hours, high-RHR nights | ✅ |
| 10 | `LampFlicker`, `GhostMotion` (pure) | ✅ |
| 11 | `HauntedStage` canvas, age text, tap captions, grain, vignette, sunrise | ✅ |
| 12 | `HouseViewModel` signals + `HouseScreen` layout (stage first, rooms below) | ✅ |
| 13 | Unit tests: night signals, flicker, ghost motion | ✅ |
| 14 | Compile, run unit tests, fix failures (77 tests pass, APK builds) | ✅ |
| 15 | Build the APK and check on the phone (needs the user) | ⬜ |
