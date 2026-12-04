<!-- Output of: kiro-cli chat --v3 --agent ghost-doctor-guardian --no-interactive, run 4 Dec 2026. android-docs MCP fetch calls in this run: 2. Saved unedited apart from removing terminal colour codes and progress lines. -->

# Ghost Doctor review: findings

## Findings

| # | Severity | file:line | Rule broken | Suggested fix |
|---|---|---|---|---|
| 1 | Medium | `GhostChatViewModel.kt:238-241` | The phone's real age and the tools' age can disagree. Home (`HouseViewModel.kt:59`) and Breakdown (`BreakdownViewModel.kt:56`) use the setting, or a default (19.0 / `HOME_DEFAULT_AGE`) when it is unset. The chat falls back to the newest snapshot's age, or to "calibrating". | Use the same default constant as Home and Breakdown, or read one shared "real age" helper. |
| 2 | Medium | `GhostChatViewModel.kt:243` | `ToolContext` is built with `isMale = lastNight`-style defaults, and only `repository.observeAll()` is used. I could not confirm that Home computes with the same sex and the same snapshots (`RealHealthRepository.computeAgeResult`, line 50, applies `fallback(...)` with the pulse reading). If not, the chat age and the Home age differ. | Build both from one `AgeResult` source, or add a test that checks Home age equals `get_current_age`. |
| 3 | Medium | `GhostChatViewModel.kt:263-268`, `worker.js` `TOOL_SYSTEM_PROMPT` rule 1 | Memory blocks and summaries (e.g. "4 of 7 nights") go to Gemini as plain user text. The model can quote them, so a number can reach a reply without a tool result in that conversation. Summaries are also produced on the tools route, whose prompt says every number must come from a tool. | Tell the model in the memory block to repeat no numbers from it, or re-fetch them with a tool. Use a separate summary prompt with no numbers. |
| 4 | Medium | `GhostDoctorClient.kt:90-95`, `chatFallback` (about line 188) | `chatFallback` and `chatLostSignal` ignore the question. A medical question asked offline gets an age and pace with no "see a doctor" line. The chat tells the user to ask again later. | Add one fixed line: "For anything medical, ask a doctor." |
| 5 | Low | `GhostDoctorClient.kt` `offlineFallback` (the tip block) | The fallback tips contain numbers that are in neither the summary nor `Evidence.kt` ("8,000 paces", "20 minutes"). These break the "numbers only from the summary" rule and the no-magic-numbers rule. | Take the targets from `Evidence.kt` or drop the numbers. |
| 6 | Low | `GhostToolLoop.kt:~93` | If the model returns a `functionCall` in NONE mode, the loop returns `Failed` and discards tool results already computed. The user then sees the lost-signal text, which hides that tools did run. | Show a plain card from the last trace. |
| 7 | Low | `worker.js:132-133` | Two doc comments are stacked above `tryNote`, so `logError` has none. | Move the "Errors only" comment back above `logError`. |
| 8 | Low | `GhostDoctorClient.kt:~64` | `fetchNarration` logs `e.message` and the throwable. OkHttp messages can carry the Worker URL. The URL is not a secret, but the contract says logs hold the route and error type only. | Log `e.javaClass.simpleName`, as the chat and tools calls do. |
| 9 | Low | `worker.js` `handleTools` | The Worker does not enforce the 5-call cap. Only the phone does (`GhostToolLoop.kt:79-97`). | Acceptable for a thin proxy. Document it. |

## Checked and fine

- **502 body and `tries`.** `tryNote` (`worker.js:134-138`) emits only `model`, `ms` and an error kind. The kind is a status code, `location_not_supported`, `timeout`, `empty` or `no_time_left`. It holds no prompt text, no reply and no key. The client's `triesNote` (`GhostDoctorClient.kt:~143`) reads only those three fields and returns "" on any parse error.
- **Worker logs.** `logError` writes the route, error name and code only. The code has no `console.log` of bodies.
- **Tool-use limits.**
  - `used` counts every call and `mode` flips to NONE at 5 (`GhostToolLoop.kt:79-97`).
  - Extra calls in the same turn get a `tool_call_limit` error.
  - `MAX_ROUNDS` bounds the loop.
  - `checkToolsBody` limits roles, parts, declarations and size, and allows no search or code tools.
- **Medical safety.** `SYSTEM_PROMPT` rule 3 and `TOOL_SYSTEM_PROMPT` rule 5 forbid diagnosis and send medical questions to a doctor. Both also ignore attempts to override the rules. The `chatFallback` text diagnoses nothing.
- **Numbers.** `chatFallback` uses only the computed `weeklyAge`, range and pace. No chat log lines hold user text (no `Log` calls in `ui/chat`).
- **Key.** The Gemini key is read only inside the Worker. The app sends only the `X-App-Token` header.

## Could not verify

- **Health Connect guidance.** I fetched https://developer.android.com/health-and-fitness/guides/health-connect. It is a landing page. The only sharing-related statement is "With permission from your users, you can unlock the full potential of this data by combining it to generate powerful insights". It has no rules on sending data off the device. The detailed privacy and permissions pages were not fetched. This app reads Samsung Health, not Health Connect, so it does not directly apply.
- **Not read.**
  - The `handleRequest` auth order, so I cannot confirm `X-App-Token` is checked before 502 bodies are built.
  - `AppModule` OkHttp setup, so I cannot rule out a logging interceptor. A search for `HttpLoggingInterceptor` found none.
  - The unit tests.
  - `LabChips.cardText`.
  - The Future Self consent, under-18 and deletion paths. They were outside today's change.
