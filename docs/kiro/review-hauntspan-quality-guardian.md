<!-- Output of: kiro-cli chat --v3 --agent hauntspan-quality-guardian --no-interactive, run 4 Dec 2026. android-docs MCP fetch calls in this run: 1. Saved unedited apart from removing terminal colour codes and progress lines. -->

# Engine and Health Connect review

I found no engine or Health Connect bugs by running anything. I read the code and did not run any tests, so the "covered" calls below are from reading the test files.

## Engine rules vs tests

| Rule | Test | Status |
|---|---|---|
| Shift clamped to ±10 | `AgeModelTest` (+10 and −10 cases), `AgeModelPropertyTest:67` | Covered |
| Pace clamped to [-1, 3] | Property test only, and only inside `if (r is Computed)` | **Weak**: no test forces the bound |
| 21-day gate | `AgeModelTest:43`, property `:94` | Covered |
| 4-metric gate | `AgeModelTest:53` uses 2 metrics | **Weak**: no 3-vs-4 boundary |
| Missing metric = 0 years | property `:78` (point estimate) | Covered |
| Overlap at half weight | `combineCluster` test (`AgeModelTest:~150`), one mixed-sign example | **Weak**: cluster membership untested |
| No NaN or infinity | Finite checks (`AgeModelPropertyTest:67`, `:101`) | **No test.** Generators exclude non-finite values (`:31`, `:126`) |
| Deterministic Monte Carlo | property `:87` (same inputs, same output) | Covered |
| Monte Carlo draws clamped | None | **No test** |
| Range ordering | `AgeModelTest`, property | Covered |

I read only the first 125 lines of `MetricFunctionsTest.kt`. It has tests for sleep duration, SRI, steps and the start of zones-low. I did not check the rest of the nine metric functions.

## Findings

| Severity | file:line | Problem | Fix |
|---|---|---|---|
| High | `MetricFunctions.kt` (`sleepConsistencyLnHr`, `stepsLnHr`, `restingHrLnHr`), `AgeModel.kt:~100` | By reading the code, a NaN steps, SRI or resting-HR average gives a NaN `weeklyAge`. `coerceIn` passes NaN through, and `steps <= 0.0` is false for NaN. This breaks the "no NaN" rule. | Treat non-finite inputs as null in `pointEstimate` and `compute`. Add NaN and ±∞ generators to the property tests. |
| Medium | `AgeModel.kt:162`, `:459` | `avgVo2 ?: avgRestingHr, avgRestingHr` counts resting HR twice when VO2max is missing. Three real metrics can pass the 4-metric gate. | Count each metric once, or document that this is intended. Add a test with exactly 3 and exactly 4 metrics. |
| Medium | `AgeModelPropertyTest.kt:135` | The test name says "age or its range", but the range is never compared. | Assert `rangeLow` and `rangeHigh` match after shuffling. |
| Medium | `HealthConnectSource.kt:82` | The read loop stops silently at 50,000 records. A large heart-rate history could cut off and change the age with no warning. | Log when the cap is hit, or aggregate instead. |
| Medium | `HealthConnectSource.kt:94` | `daysAgo` truncates to UTC midnight. `dailySteps` uses local-day boundaries. Windows can shift by up to a day. | Use `LocalDate.now(zone).minusDays(d).atStartOfDay(zone)`. |
| Low | `HealthConnectSource.kt:108-109` | `hr()` runs once per exercise session, so a 90-day window makes many reads. | Read heart rate once for the window and slice it per session. |
| Low | `HealthSyncWorker.kt:23` | `Result.retry()` when `count == 0` retries forever for a user with no data. | Return `success` after N attempts, or when `canRead()` is true and the data is empty. |
| Low | `AgeModel.kt:~112` | The 21-day gate uses `snapshots.size`, not distinct dates. | Count distinct dates. |

## Health Connect against the guide
Source: https://developer.android.com/health-and-fitness/guides/health-connect/develop/get-started

Only the first 12,000 characters came back from the fetch, so I did not read the rest of the page. In the part I read, these match:
- `<uses-permission>` entries for all nine read types and background read are in `AndroidManifest.xml:22-34`.
- The `<queries>` entry for `com.google.android.apps.healthdata` is at `AndroidManifest.xml:46`.
- The rationale activity filter and the `VIEW_PERMISSION_USAGE` alias are at `AndroidManifest.xml:86` and `:97-98`.
- `getSdkStatus` is checked before `getOrCreate` (`HealthConnectSource.kt:69`).
- Granted permissions are re-read each time (`:71-72`, `PermissionManager.kt:64`), as the guide asks.
- Permissions are requested through `createRequestPermissionResultContract` (`MainActivity.kt:62`).

Gap: the guide shows `getFeatureStatus(FEATURE_READ_HEALTH_DATA_IN_BACKGROUND)` before scheduling background reads. A search found no such call. `MainActivity.kt:95` asks for the background permission on SDK 34 and later without it. `canRead()` (`HealthConnectSource.kt:92`) partly covers this, but it only tests steps. Suggested fix: check the feature status before relying on the background permission.

## Checked and fine
- Per-metric functions return 0 for null input.
- Cluster math is largest plus 0.5 times the rest (`AgeModel.kt:225`).
- The Monte Carlo seed is fixed (`AgeModel.kt:251`).
- The shift and the per-draw shift are both clamped.
- Pace is clamped at `AgeModel.kt:420`.
- The Health Connect path is read-only.

## Not verified
- The remaining `MetricFunctionsTest` cases.
- `Evidence.kt` values and their citations.
- Room migrations.
- The Samsung Health permission flow.
- The Wear OS Data Layer payload (areas 4 and 5 of your brief).
- Main-thread use outside the files above.
- Whether the property tests pass.
- The Health Connect guide after the first 12,000 characters.

