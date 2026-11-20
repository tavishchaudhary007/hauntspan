# Watch Age — Acceptance Criteria

> Source: SPEC.pdf (Kiroween 2026, Frankenstein Category). Section 8 overrides all earlier sections on conflict.

---

## AC-1 · Data Layer (Phase 1)

- [ ] App requests all required Samsung Health permissions on first launch.
- [ ] App handles permission denial gracefully (shows explanation, does not crash).
- [ ] Readers implemented for: user profile, steps, sleep, heart rate, exercise, body composition.
- [ ] Probe screen displays raw values from every reader in a scrollable list.
- [ ] Probe screen has an **Export JSON** button that writes a snapshot file to external storage and shows a share intent.
- [ ] Phase 1 is fully working (all permissions flow, all readers return data, Probe screen shows and exports) before Phase 2 code is merged.

## AC-2 · Metrics Engine (Phase 2)

- [ ] Nine metric functions exist as pure top-level Kotlin functions in `MetricFunctions.kt`.
- [ ] Each function accepts only plain numeric types (no Android dependencies).
- [ ] Every numeric coefficient is imported from `Evidence.kt`; zero magic numbers in `MetricFunctions.kt`.
- [ ] **sleep duration** — maps hours slept to ±years using health-target referent.
- [ ] **sleep consistency (SRI)** — SRI = 100 for identical bedtimes must yield 0 delta years.
- [ ] **steps** — 10 000 steps/day referent; Jurca scaling applied.
- [ ] **HR zones 1–3** — moderate aerobic minutes referent.
- [ ] **HR zones 4–5** — vigorous aerobic minutes referent; HRmax rule applied.
- [ ] **strength minutes** — 150 min/week referent.
- [ ] **VO2max** — Jurca VO2max fallback used when device does not report VO2max directly.
- [ ] **resting HR** — lower is better; target ≤ 60 bpm.
- [ ] **lean body mass** — body composition referent; missing-metric rule applied when unavailable.
- [ ] Unit tests cover synthetic boundary cases (see AC-2-Tests below).
- [ ] Phase 2 is fully working (all nine functions pass all tests) before Phase 3 code is merged.

### AC-2-Tests (required synthetic cases)

| Test | Input | Expected |
|------|-------|----------|
| SRI identical days | SRI = 100 | delta years = 0 |
| SRI worst case | SRI = 0 | delta years = max positive |
| Steps at referent | 10 000 steps/day × 21 days | delta years ≈ 0 |
| VO2max fallback | VO2max field absent | Jurca estimate used, no crash |
| Missing lean mass | body comp absent | missing-metric rule applied, no crash |
| HR zones clamp | zone 4–5 > 300 min/week | result clamped, no overflow |
| Resting HR target | resting HR = 60 | delta years ≈ 0 |

## AC-3 · Age Model (Phase 3)

- [ ] `AgeModel` accepts a list of exactly 21 `HealthSnapshot` entries and returns `AgeResult`.
- [ ] `AgeResult` contains: `weeklyAge`, `rangeLow`, `rangeHigh`, `paceOfAging`, `perMetricYears` (map), `notableEvents` (list of strings).
- [ ] `years = 10 × ln(metric_ratio)` formula is used.
- [ ] Cluster overlap rule is applied when two or more metrics are in the same direction.
- [ ] Result is clamped to ±10 years.
- [ ] Monte Carlo simulation produces `rangeLow` / `rangeHigh` (ordered: low ≤ high).
- [ ] `Insufficient` result returned when fewer than 21 days are available.
- [ ] Unit tests: clamp at +10, clamp at −10, `Insufficient` with < 21 days, Monte Carlo range ordered.

## AC-4 · Demo Mode

- [ ] A Demo Mode toggle exists in the app (Settings or nav bar).
- [ ] In Demo Mode, `demo_data.json` (bundled asset, 21 days, all nine metrics populated) is loaded instead of Samsung Health.
- [ ] Demo Mode works without a Samsung Health connection (runs in emulator).
- [ ] Demo Mode is clearly labelled in the UI; no production data is modified.

## AC-5 · Ghost Doctor (Phase 4 backend)

- [ ] AWS Lambda exists at a known HTTP API Gateway endpoint.
- [ ] Lambda accepts POST `{ age, range, pace, perMetricYears, notableEvents }`.
- [ ] Lambda calls `gemini-2.0-flash` (fallback: `gemini-1.5-flash`); Gemini API key is **only** in the Lambda environment variable, never in the app.
- [ ] Lambda returns a JSON object `{ message: string }`.
- [ ] Lambda response is a creepy ghost-doctor narration ≤ 300 words.
- [ ] App sends the payload at most once per week (WorkManager one-time request, tagged).
- [ ] Network client uses the endpoint URL from `BuildConfig.GHOST_DOCTOR_URL` (injected at build time, not hardcoded).

## AC-6 · Haunted House UI (Phase 5)

- [ ] **House screen** shows `weeklyAge`, range, and `paceOfAging`.
- [ ] House screen shows nine rooms (one per metric); room appearance reflects metric health (healthy / warning / danger).
- [ ] **Breakdown screen** shows all nine metrics with their per-metric contribution as a bar chart (positive = older, negative = younger).
- [ ] **Trends screen** shows `weeklyAge` history (up to 90 days) as a line chart and `paceOfAging` as a second chart.
- [ ] **About screen** explains all nine metrics, the age model formula, the ±10-year clamp, the 21-day gate, and Monte Carlo range.
- [ ] Bottom navigation bar connects House → Breakdown → Trends → About.
- [ ] Dark haunted visual theme applied throughout (deep blacks, muted greens, amber accents).
- [ ] Ghost Doctor speech-bubble dialog shown on House screen after Lambda responds.

## AC-7 · Engineering Constraints

- [ ] `minSdk 29`, `targetSdk 35`, Java 17 toolchain.
- [ ] Samsung Health Data SDK v1.1.0 `.aar` placed in `app/libs/`.
- [ ] All numeric constants in `Evidence.kt`; every constant has a citation or `"design choice"` label.
- [ ] No magic numbers in any production `.kt` file outside `Evidence.kt`.
- [ ] `.\gradlew lint` passes with no errors.
- [ ] `.\gradlew testDebugUnitTest` passes (all MetricFunctionsTest and AgeModelTest cases green).
- [ ] `.\gradlew assembleDebug` produces an APK with no build errors.
- [ ] No `GEMINI_API_KEY` string anywhere in `app/` source tree.
- [ ] On-save hook runs `testDebugUnitTest` on any `.kt` file save.
