# Ghost Doctor Tools: tasks

| # | Task | Status |
|---|------|--------|
| 1 | Spec (requirements, design, tasks) and steering `.kiro/steering/ghost-doctor-tools.md` | done |
| 2 | Engine read-only helpers: `HabitAverages`, `pointEstimate`, `windowAverages`; `compute` uses them | done |
| 3 | `ToolHabit`, `ToolConstants`, `ToolRegistry` (seven tools, schemas, validation, clamping) | done |
| 4 | `GhostToolLoop` (5-call cap, mode NONE, unchanged model turns) and `GhostDoctorClient.toolTurn` | done |
| 5 | Worker `tools` action, tool system prompt, 48 KB route limit, tests | done |
| 6 | Chat: loop in the ViewModel, `LabChips` offline cards, chips, lab chip, provenance sheet, cauldron line, previews | done |
| 7 | Tests: tools on fixtures, properties, loop with a fake Gemini | done |
| 8 | Deploy the Worker (`npx wrangler deploy`) and check live on the phone: chips online and offline, sheet, TalkBack | todo |

Built notes:
- 23 tool and loop tests pass; engine tests unchanged and passing. Worker tests: 18 of 18.
- The old `chat` action and its prompt are unchanged, for older app builds. The Home Consult
  narration is unchanged.
- The Worker must be redeployed before the app's new chat works online; until then the app falls back
  to the offline chip cards and the lost-signal reply.
