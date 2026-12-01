# Ghost Doctor tool contract

Applies to every change to the Ghost Doctor chat, its AI layer (`app/.../network/`), its tools
(`app/.../network/tools/`) and the Worker (`worker/ghost_doctor/`). Spec:
`.kiro/specs/ghost-doctor-tools`.

## Numbers
- Every health number the Ghost Doctor says comes from a tool result in the same conversation. The
  model never estimates, re-rounds or invents one. If no tool can answer, it says so.
- Tools compute with Hauntspan's own engine (`AgeModel.pointEstimate`, `AgeModel.compute`). Tools
  never carry their own age maths. The engine may gain read-only helpers only; its maths stays as is.

## Where things run
- Tools run on the phone, against local data. The Worker is a thin proxy: it checks the shape, adds the
  system prompt, forwards `contents`, `tools` and `toolConfig` unchanged, and returns the model's
  `content` unchanged (thought signatures included).
- The Gemini key is a Worker secret. No keys in the repo, the app or the APK.
- The Worker never logs or stores request or response bodies. Logs hold the route and error type only.

## What may leave the phone
- Aggregates only: daily or weekly averages, years per habit, ages, ranges, counts.
- Dates at day level at most. No raw samples, no clock times, no identifiers (names, device ids,
  record ids).

## Every tool
- Has a JSON schema in `ToolRegistry.declarations()` and a constant name in `ToolRegistry`.
- Validates its arguments. Bad input returns `{"error": "invalid_argument", "detail": ...}`, never
  an exception.
- Clamps values to the realistic range in `ToolHabit` and says so in the result (`clamped`).
- Reports missing data per habit; it never fills gaps with made-up values.
- Returns a plain-words input and result (`ToolTrace`) for the "Calculated in the lab" sheet.
- Keeps its limits in `ToolHabit` or `ToolConstants`, not inline.
- Has unit tests on fixture data. Shared properties stay true: what_if with current values returns the
  current age exactly; clamped values stay in range; a week compared with itself is zero;
  best_next_step never saves negative years.

## The loop
- At most `ToolConstants.MAX_TOOL_CALLS` (5) tool calls per user message. After that the model must
  answer with what it has (calling mode NONE).
- On a network or Worker failure, the chips still work: the chip's tool runs locally and its result is
  shown as a plain card with no AI wording.

## Voice
- Spooky and mischievous, but the answer comes first, then one clear next step.
- Wellness only. No diagnosis. Medical-sounding questions go to a doctor. The screen disclaimer stays.
