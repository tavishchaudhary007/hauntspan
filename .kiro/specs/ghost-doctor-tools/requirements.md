# Ghost Doctor Tools: requirements

v1, 30 Nov 2026. The Ghost Doctor stops guessing. Every number it says (years, ages, averages,
differences) comes from Hauntspan's own age engine, through Gemini function calling. Example:
"What if I slept 8 hours?" runs the engine with sleep set to 8 h and answers "You'd be 2.1 years
younger: 34.6 instead of 36.7."

Changes only: the Ghost Doctor chat screen, its chat and AI layer, and the Worker. The engine may
gain read-only helpers; its maths does not change. Unchanged: Home (including the Consult narration),
Breakdown, Trends, About, the portrait, the monster and the watch app. No keys in the repo. The
contract is in `.kiro/steering/ghost-doctor-tools.md`.

## GDT-1 Architecture
- GDT-1.1 Gemini function calling: function declarations, functionCall and functionResponse parts.
- GDT-1.2 Tools run on the phone against the real engine and local data. The Worker stays a thin
  proxy: a new `tools` action forwards `tools`, `toolConfig` and `contents` (with functionCall and
  functionResponse parts) unchanged and returns the model's content unchanged.
- GDT-1.3 The API key stays a Worker secret. The Worker never logs or stores request bodies.
- GDT-1.4 Loop on the phone: send the chat and the declarations, run each functionCall locally, send
  a functionResponse, repeat until Gemini answers in text. At most 5 tool calls per user message;
  then the model is asked to answer with what it has (calling mode NONE).
- GDT-1.5 Only aggregates are sent: daily or weekly averages, years per habit, day-level dates. Never
  raw samples, times finer than a day, or identifiers.

## GDT-2 Tools (Kotlin `ToolRegistry`)
Each tool has a JSON schema, validates and clamps its arguments, and returns JSON or an error object.
- GDT-2.1 `get_current_age()`: chronological age, equivalent age, likely range, and years per habit
  for all nine habits.
- GDT-2.2 `what_if(changes)`: a list of `{habit, value}`; habit is one of sleep_duration,
  sleep_consistency, resting_hr, vo2max, zone45_minutes, zone13_minutes, strength, body_fat, steps;
  value in the habit's own unit. Returns the new equivalent age, the difference, and per-habit years
  before and after. Out-of-range values are clamped and the response says so.
- GDT-2.3 `compare_weeks(week_a_start, week_b_start)`: ISO Mondays. Each habit's weekly average and
  years for both weeks, and the difference in equivalent age. Missing data is reported per habit.
- GDT-2.4 `best_next_step()`: one realistic step per habit (constants), ranked by years saved.
- GDT-2.5 `get_part_states()`: the Stitched Monster state of each body part.
- GDT-2.6 `get_habit_history(habit, days)`: daily values for up to 90 days, mean and trend.
- GDT-2.7 `get_last_night()`: sleep hours, stage minutes if present, baseline HR and spikes from
  `NightSpikeDetector` (spec heartbeat-requiem). "not available" when it cannot be read.

## GDT-3 Ghost Doctor behaviour (system prompt for the tools route)
- GDT-3.1 Never state a health number that did not come from a tool result in this conversation. If
  no tool can answer, say so.
- GDT-3.2 Keep the spooky, mischievous voice; answer first, then one clear next step.
- GDT-3.3 Wellness only, no diagnosis. The existing disclaimer stays on the screen.

## GDT-4 UI (Ghost Doctor screen only)
- GDT-4.1 Under any reply that used tools, a chip "Calculated in the lab" in LabNotes. Tapping it
  opens a sheet with each tool called, its inputs and its result in plain words.
- GDT-4.2 Suggestion chips: "What if I slept 8 hours?", "This week vs last week", "What should I fix
  first?", "Why is my heart patched?"
- GDT-4.3 While tools run: "Stirring the cauldron..." (static under reduced motion).
- GDT-4.4 Offline: the chips still work. The matching tool runs locally and the result shows as a
  plain card, with no AI wording.

## GDT-5 Tests
- GDT-5.1 Unit tests for each tool with fixed fixture data.
- GDT-5.2 Properties: what_if with current values returns the current age exactly; clamping keeps
  values in range; compare_weeks of a week with itself is zero; best_next_step never saves negative
  years.
- GDT-5.3 Loop tests with a fake Gemini: single call, chained calls, the 5-call cap, an invalid
  argument returns an error object, a network failure falls back.
- GDT-5.4 Worker test: tool parts pass through unchanged and nothing is logged.
- GDT-5.5 Previews: reply with the lab chip, the provenance sheet, the offline result card.
