# How Hauntspan uses Kiro

Everything below was checked on 4 Dec 2026 with Kiro CLI 3.5.0 on Windows. Each item says whether it is
**Implemented** (files exist), **Verified** (seen working, with evidence) or **Not verified**.

| Kiro capability | Status | Where |
|---|---|---|
| Specs | Verified, 40 specs | `.kiro/specs/` |
| Steering | Verified, 5 files | `.kiro/steering/` |
| Agent hooks | Verified on the Kiro CLI V3 engine | `.kiro/hooks/on-save.json`, `scripts/kiro/hook_kotlin_tests.ps1` |
| Custom agents | Verified, 2 agents, each run on a real review | `.kiro/agents/`, reports in `docs/kiro/` |
| MCP | Verified inside both custom agents | `mcpServers` in `.kiro/agents/*.json` |
| Property-based testing | Verified, Kotlin (Kotest) and Python (Hypothesis) | `app/src/test/java/com/watchage/engine/AgeModelPropertyTest.kt`, `lab-server/tests/` |
| Kiro Powers | Not used | see below |

## 1. Specs (40)

Every feature started as a spec in `.kiro/specs/<name>/`: `requirements.md`, then `design.md` and `tasks.md` where
the work needed them. Specs were updated before coding, and every change is logged in `docs/BUILD_LOG.md`.

| Area | Specs |
|---|---|
| Home and look | `house-ui`, `premium-ui`, `spooky-typography`, `haunted-cards-charts`, `arch-backdrop`, `ray-backdrop`, `portrait` |
| Trends | `stitched-monster`, `collage-monster-backdrop` |
| Data | `health-connect-source` |
| Ghost Doctor | `ghost-chat`, `ghost-doctor-worker`, `ghost-doctor-tools`, `ghost-doctor-memory` |
| Heartbeat Requiem | `heartbeat-requiem`, `heartbeat-requiem-v2`, `requiem-screen-cls`, `requiem-player-fixes` |
| Pulse and AR | `heart-in-a-jar`, `bedroom-ghosts`, `ar-solid` |
| Watch | `wear` |
| Future Self (call) | `future-self-call`, `future-self-realistic`, `future-self-v2`, `future-self-backdrops-v2`, `future-self-live-captions`, `future-self-reuse-recording`, `future-self-background-preparation`, `gemini-4-live-upgrade` |
| Future Self (lab call) | `real-call-realism`, `real-call-fixes`, `real-call-framing`, `lab-call-no-answer`, `lab-call-stuck-filler`, `lab-call-phone-cache`, `lab-call-speed`, `lab-call-startup-latency`, `modal-lab`, `modal-lab-snapshots` |

## 2. Steering (5 files)

| File | Purpose |
|---|---|
| `.kiro/steering/product.md` | What the app is: Galaxy Watch data to an equivalent age, shown as a haunted house with a ghost doctor |
| `.kiro/steering/tech.md` | Stack rules: Kotlin only, Compose only, minSdk 29, Java 17, real device only, core libraries and versions |
| `.kiro/steering/structure.md` | Package and module layout |
| `.kiro/steering/ghost-doctor-tools.md` | Contract for every Ghost Doctor change: tools, aggregates only, no diagnosis |
| `.kiro/steering/future-self-call.md` | Contract for every Future Self change: consent, under-18 refusal, deletion, no cloud face or voice storage |

Both custom agents load these steering files as resources.

## 3. Agent hook (verified)

`.kiro/hooks/on-save.json` uses the current hook schema (`version: "v1"`, trigger `PostFileSave`, matcher `\.kt$`,
a `command` action). The command runs `scripts/kiro/hook_kotlin_tests.ps1`. The script reads the event from STDIN,
picks the module (`:app` or `:wear`) and runs its unit tests. On failure it exits 1, so Kiro passes the failure back to
the agent. Each run is logged to `build/kiro-hooks/hook.log`.

The old file used a schema Kiro does not read (`event: "file:save"`), so it never ran. It was replaced.

**Evidence (4 Dec 2026):**

- Kiro CLI edited `build/kiro-hooks/probe/HookProbe.kt`. The log shows `event received ... module=''` and `no Kotlin module matched`.
- Kiro CLI edited a comment in `AgeModelPropertyTest.kt`. The log shows `17:54:07 event received ... module=':app'` and `17:56:05 :app testDebugUnitTest exit 0`. That run executed 551 app unit tests: 0 failures, 1 skipped.
- **Limit found:** the hook fires on the V3 engine (`kiro-cli chat --v3`, the default for interactive chat). In `--no-interactive` mode without `--v3` it did not fire.

## 4. Custom agents (verified)

Both are read-only (`fs_read` plus the MCP fetch tool). Both load the steering files and the matching specs.

| Agent | File | Reviews |
|---|---|---|
| Ghost Doctor Guardian | `.kiro/agents/ghost-doctor-guardian.json` | AI health replies: medical safety, made-up numbers, privacy of logs, consent, tool limits |
| Hauntspan Quality Guardian | `.kiro/agents/hauntspan-quality-guardian.json` | The age engine, Android and Wear OS integration, performance, regressions, test coverage |

`kiro-cli agent validate` passes for both, and `kiro-cli agent list` shows both as Workspace agents.

**Real runs (4 Dec 2026), reports saved unedited:**

- `docs/kiro/review-ghost-doctor-guardian.md`: reviewed the day's Ghost Doctor changes (real-age source, `tries` in the
  Worker's 502 body, phone log notes). It confirmed the 502 body and logs carry no text or key, and that the 5-call tool
  cap holds. It reported 9 findings. The main ones: the offline reply ignores the question, so a medical question
  asked offline gets no "see a doctor" line; memory notes can carry numbers that no tool returned; and the chat and Home
  have different fallback ages.
- `docs/kiro/review-hauntspan-quality-guardian.md`: mapped each engine rule to a test. It found that a NaN metric
  average would give a NaN age (confirmed by reading `stepsLnHr`: `NaN <= 0.0` is false and `min(NaN, x)` is NaN). It
  also found that the shuffle property test named the range but did not compare it. That test gap is fixed. The NaN
  case is recorded but not fixed, to avoid production changes before submission. It also listed Health Connect
  findings with citations.

## 5. MCP (verified inside the agents)

Server `android-docs`: the reference fetch MCP server (`uvx mcp-server-fetch`), limited with `--allowed-hosts` to
`developer.android.com`, `developer.samsung.com`, `source.android.com` and `kotest.io`. It needs no credentials.

- It is declared in each agent's `mcpServers` block.
- **Evidence:** the Ghost Doctor Guardian made 2 `@android-docs/fetch` calls (the Health Connect overview). The
  Quality Guardian made 1 (Health Connect "Get started") and checked the app's manifest permissions, `getSdkStatus`
  and permission requests against it.
- A workspace-wide `.kiro/settings/mcp.json` was not added: the tool session that built this could not write that
  path. To give every Kiro session the same server, copy the `mcpServers` block from either agent file into
  `.kiro/settings/mcp.json`.

## 6. Property-based testing (verified)

**Kotlin, new:** `app/src/test/java/com/watchage/engine/AgeModelPropertyTest.kt`, Kotest Property 5.9.1 (test-only
dependency `libs.kotest.property`). There are 12 properties, all with fixed seeds, derived from the rules in
`AgeModel.kt` and `docs/SPEC.pdf`:

1. The shift stays within ±10 years and is finite for any input, including extremes and nulls (2,000 cases).
2. Missing metrics add 0 years.
3. Identical inputs give identical results.
4. Fewer than 21 days is always "calibrating".
5. A history with no metrics is "calibrating" and does not crash.
6. Computed age, range and pace are finite, range low ≤ high, and pace stays in [-1, 3].
7. Extreme day values (±1e9) never crash the engine.
8. Day order does not change the age, its range or the years per habit.
9. More steps never cost years.
10. A higher Sleep Regularity Index never costs years.
11. More moderate minutes never cost years.
12. A lower resting heart rate never costs years in the plausible range.

Sleep duration is not tested for monotonicity, because its curve is U-shaped by design.

**Python, existing:** Hypothesis 6.122.3 in the lab server: `test_splitter_never_loses_or_reorders_text`,
`test_cache_key_is_stable` and `test_scheduler_property_never_repeats_or_goes_back_to_back`, in
`lab-server/tests/test_server.py` and `test_v2.py`.

**Results (4 Dec 2026):**

| Suite | Command | Result |
|---|---|---|
| Kotlin property tests | `.\gradlew :app:testDebugUnitTest --tests "com.watchage.engine.AgeModelPropertyTest"` | 12 passed |
| All app unit tests (run by the hook) | `:app:testDebugUnitTest` | 551 tests, 0 failures, 1 skipped |
| Python lab tests with Hypothesis | `python -m pytest -q tests/test_server.py tests/test_v2.py` | 40 passed |
| Worker tests | `node worker/ghost_doctor/test_worker.mjs` | 33 passed |

## 7. Kiro Powers (not used)

Kiro CLI 3.5.0 has `kiro-cli powers install`. No Power was installed: none was found that adds verified help for this
stack (Android, Kotlin, Wear OS, Cloudflare Workers) within the time left before submission.

## 8. Also used: Kiro as the coding agent

The app, the Worker, the lab server and the tests were written with Kiro's agent, working spec-first and logging each
change in `docs/BUILD_LOG.md`.
