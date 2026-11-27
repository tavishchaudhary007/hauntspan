# Haunted House Stage — Design

## Data flow

```
Samsung Health --> HeartRateReader (raw readings only) --+
                   SleepReader (sleep sessions) ---------+--> RealHealthRepository
RealHealthRepository --> NightSpikes.analyzeNights (engine, local time zone)
                     --> HealthSnapshot.nightSpikeHours + sleepRhrBpm (Room v2)
HealthSnapshot (live or demo) --> NightSignals.analyze --> events
AgeModel.buildNotableEvents ----> notableEvents --> ghost doctor summary + chat
HouseViewModel --> buildStageSignals --> HauntedStage (lamps, ghosts, sunrise)
```

## Engine (`engine/NightSignals.kt`)

| Piece | Job |
|---|---|
| `NightSpikes.analyzeNights` | Per sleep session (3 h or longer): lowest rolling 5-min mean, spike readings, spike episode start hours in local time. Night key = evening date. |
| `NightSignals.analyze` | Last 7 snapshots to events, flagged-night count, grouping by hour. |
| `NightSignals.isBadSleep` | Reuses `sleepDurationLnHr` and `sleepConsistencyLnHr` on last night. Bad above 0.3 years. |

All numbers are in `Evidence.kt` (`NIGHT_*`, `HIGH_SLEEP_RHR_BPM`, `BAD_SLEEP_YEARS_THRESHOLD`, `GHOST_MAX_COUNT`). The spike numbers are the values that were in `HeartRateReader`.

## Data layer (small, approved)

- `HeartRateData.readings` replaces the old spike strings (spike code removed from the reader).
- `SleepData.sessions` exposes raw sleep sessions.
- `HealthSnapshot` + `nightSpikeHours: String?`, `sleepRhrBpm: Double?`.
- `AppDatabase` version 2 with `AutoMigration(1, 2)`. Schemas are exported to `app/schemas/` (v1 exported before the change).
- Sync overwrites a day's two fields each time; only the last 7 nights are used.

## Stage (`ui/house/stage/`)

| File | Job |
|---|---|
| `StageSignals.kt` | `badSleep`, one reason per ghost, `sunrise`. |
| `LampFlicker.kt` | Pure. Steady = 1. Unsteady = random steady/dip/near-blackout segments plus short stutter bursts. Seeds differ per lamp. |
| `GhostMotion.kt` | Pure. DRIFT (wander) → FROZEN → DART (smoothstep) → DRIFT. |
| `HauntedStage.kt` | Canvas: gradients, sunrise, beams, lamps, ghosts, halo, vignette, grain. Frame loop at ~30 fps. |

- Frame loop runs inside `repeatOnLifecycle(STARTED)`, so it stops when the screen is not visible.
- `Settings.Global.ANIMATOR_DURATION_SCALE == 0` → no loop: steady (slightly dim after bad sleep) lamps and still ghosts.
- The age is a normal `Text` above the canvas, so flicker never changes it. A dark halo and a text shadow keep it readable.
- Ghost "blur" = radial glow plus a larger faint copy (no `RenderEffect`, so it works on older phones).
- Beam fade: a ghost's alpha drops by up to 55% on the beam axis.
- Tap: nearest ghost within 2 radii shows its reason for 3.5 s.
- `HouseScreen`: first page is the stage at full height; the old content follows below.
- Ghost count = min(5, flagged nights). A night is flagged by a spike or a sleeping RHR above 68 bpm. Reasons cycle through the events.
- Old snapshots with no night data keep the old rule (latest resting HR above 68): one ghost.

## Demo

`demo_data.json`: last night 5.4 h sleep, SRI 58. Last 7 nights carry spike hours and sleeping RHR: 4 nights above 68 bpm, "2 AM" spikes on 3 nights. A unit test checks that it triggers the flicker and 5 ghosts.
