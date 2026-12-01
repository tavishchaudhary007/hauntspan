# Ghost Doctor Tools: design

## Files
Engine (read-only helpers, same maths):
- `engine/AgeModel.kt`: `HabitAverages`, `PointEstimate`, `AgeModel.pointEstimate(averages, age)` and
  `AgeModel.windowAverages(snapshots)`. `compute` now calls `pointEstimate`, so tools and the app
  can never disagree. The existing engine tests guard the maths.

AI layer, `network/tools/` (pure Kotlin + Gson, unit-tested):
- `ToolHabit.kt`: the nine habits (id, engine key, unit, realistic range, improvement step) and
  `ToolConstants` (5-call cap, history 7-90 days, compare window 180 days).
- `ToolRegistry.kt`: `ToolContext` (snapshots, age, today, last night), the seven tools, their
  declarations, and `ToolTrace` (inputs and result in plain words for the sheet).
- `GhostToolLoop.kt`: the function-calling loop over a `GhostToolTransport`.
- `LabChips.kt`: the four chips, the tool each runs offline, and the offline card text.
- `network/GhostDoctorClient.kt`: `toolTurn` posts `{action:"tools", contents, tools, toolConfig}`.

UI: `ui/chat/GhostChatViewModel.kt` (runs the loop, falls back to chip tools), `GhostChatScreen.kt`
(chips, lab chip, cauldron line), `LabProvenance.kt` (chip, sheet, offline card, previews).

Worker: `worker/ghost_doctor/worker.js` gains `handleTools` and `TOOL_SYSTEM_PROMPT`.

## Values and units
| Habit | Unit | Range | Step |
|---|---|---|---|
| sleep_duration | h/night | 3-12 | +0.5 |
| sleep_consistency | SRI | 0-100 | +5 |
| resting_hr | bpm | 35-110 | -3 |
| vo2max | ml/kg/min | 15-80 | +2 |
| zone45_minutes | min/week | 0-300 | +20 |
| zone13_minutes | min/week | 0-1000 | +30 |
| strength | min/week | 0-600 | +30 |
| body_fat | % (100 - lean %) | 4-60 | -2 |
| steps | steps/day | 0-40,000 | +2,000 |

- what_if edits the engine's window averages and runs `pointEstimate`. When every change equals the
  current value, the current estimate is returned as is, so the age matches bit for bit.
- compare_weeks: per-day fields (night hours, rolling SRI, steps, sleeping RHR, run VO2max, scan lean
  mass) averaged over the 7 days; minute habits are the 7-day sum of day minutes, else the mean of
  the stored weekly value. Missing habits count as zero years in that week's estimate, and are
  listed as missing.
- best_next_step clamps the step to the range and reports `max(0, before - after)`.
- get_last_night sends the night's end date, hours, stage minutes, baseline and each spike's peak,
  minutes and severity. No clock times (GDT-1.5).

## Loop
```
contents = history (text) + question
repeat (max 7 rounds):
  mode = AUTO, or NONE once 5 calls ran
  content = Worker(contents, declarations, mode)        // null or throw -> Failed
  no functionCall -> Answer(text, traces)
  append content unchanged (keeps thoughtSignature)
  run each functionCall (or "tool_call_limit" error past 5), append functionResponse parts
```
Failed -> the chip's tool runs locally (plain card), else the existing lost-signal reply.

## Worker `tools` action
Checks shape only: roles user/model, parts with text, functionCall, functionResponse,
thoughtSignature or thought; one tools entry with functionDeclarations only (no search or code);
mode AUTO, ANY or NONE. Body up to 48 KB on this route (16 KB elsewhere). Sends
`systemInstruction` (tool prompt), the contents, tools and toolConfig unchanged, thinking budget 0,
1,024 output tokens, with the same model fallback and time budget as chat. Returns `{content}`.
Logs only route and error type.
