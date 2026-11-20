# Watch Age — Architecture & Design

> Kiroween 2026 · Frankenstein Category

---

## Six-Phase Architecture

```
Phase 1 ──► Phase 2 ──► Phase 3 ──► Phase 4 ──► Phase 5 ──► Phase 6
Data Layer   Metrics     Age Model   Backend     UI          Polish
+ Probe      Engine      + Monte     (Lambda +   (Haunted    (Lint,
Screen       (pure       Carlo       Gemini)     House)      tests,
             Kotlin)                             Compose)    APK)
```

### Phase 1 · Data Layer + Probe Screen
- Samsung Health SDK integration (`.aar`, read-only, developer mode).
- Permission manager requests all required data types on first launch.
- Six readers: `UserProfileReader`, `StepsReader`, `SleepReader`, `HeartRateReader`, `ExerciseReader`, `BodyCompositionReader`.
- `HealthSyncWorker` (WorkManager, daily) calls all readers → maps to `HealthSnapshot` → upserts via Room DAO.
- `ProbeScreen` (Compose) shows raw values, Export JSON button.
- Gate: Phase 1 must be green before Phase 2 is started.

### Phase 2 · Metrics Engine
- `MetricFunctions.kt` — nine pure top-level functions, no Android imports.
- All coefficients imported from `Evidence.kt`.
- `MetricFunctionsTest.kt` — JUnit 4, synthetic boundary cases.
- Gate: all nine functions pass all tests before Phase 3 is started.

### Phase 3 · Age Model
- `AgeModel.kt` — accepts `List<HealthSnapshot>` (21 entries), returns `AgeResult`.
- Formula: `years = 10 × ln(metric_ratio)` per metric.
- Cluster overlap rule, ±10-year clamp, Monte Carlo for range.
- `AgeModelTest.kt` — clamp, insufficient, range ordering.
- Gate: AgeModel tests green before Phase 4 is started.

### Phase 4 · Ghost Doctor Backend
- AWS Lambda (`lambda/ghost_doctor/`) — Python or Node.js.
- Accepts POST `{ age, range, pace, perMetricYears, notableEvents }`.
- Calls `gemini-2.0-flash` (fallback: `gemini-1.5-flash`); API key in Lambda env var only.
- Returns `{ message: string }` (creepy ghost-doctor narration ≤ 300 words).
- API Gateway HTTP endpoint URL injected into app as `BuildConfig.GHOST_DOCTOR_URL`.
- App fires request at most once per week via WorkManager.

### Phase 5 · Haunted House UI
- Four screens connected by bottom navigation bar.
- Dark theme: deep blacks, muted greens, amber accents.
- Ghost Doctor speech-bubble dialog on House screen.

### Phase 6 · Polish & Verification
- `.\gradlew lint` — zero errors.
- `.\gradlew testDebugUnitTest` — all cases green.
- `.\gradlew assembleDebug` — clean APK.
- Grep check: no magic numbers in production `.kt` outside `Evidence.kt`.
- Grep check: no `GEMINI_API_KEY` in `app/` tree.

---

## Nine Metrics

| # | Metric | Samsung Health Source | Referent |
|---|--------|-----------------------|----------|
| 1 | Sleep duration | Sleep sessions | 7–9 h/night |
| 2 | Sleep consistency (SRI) | Sleep session times | SRI = 100 (identical times) |
| 3 | Daily steps | Step count | 10 000 steps/day |
| 4 | HR zones 1–3 (moderate aerobic) | Exercise heart rate | 150 min/week |
| 5 | HR zones 4–5 (vigorous aerobic) | Exercise heart rate | 75 min/week (HRmax rule) |
| 6 | Strength minutes | Exercise type | 150 min/week |
| 7 | VO2max | Exercise / body comp | Jurca fallback if absent |
| 8 | Resting HR | Heart rate tracker | ≤ 60 bpm |
| 9 | Lean body mass | Body composition | Missing-metric rule if absent |

### Formula

```
delta_years_i = 10 × ln(metric_i / referent_i)   # per metric
weeklyAge     = chronological_age + Σ(weight_i × delta_years_i)
```

Weights and referent values are defined in `Evidence.kt` with citations.

---

## Screen Map

```
┌─────────────────────────────────────────────────────┐
│  App Launch                                         │
│    └─► Permission Request Flow (PermissionManager) │
│          ├─► Granted ──► House Screen (home)        │
│          └─► Denied  ──► Explanation + Retry       │
└─────────────────────────────────────────────────────┘

Bottom Navigation
┌──────────┬────────────┬──────────┬─────────┐
│  House   │ Breakdown  │  Trends  │  About  │
│ (home)   │            │          │         │
└──────────┴────────────┴──────────┴─────────┘

House Screen
  ├── weeklyAge, rangeLow–rangeHigh, paceOfAging
  ├── Nine room tiles (health status per metric)
  ├── Ghost Doctor dialog (speech bubble, weekly)
  └── Demo Mode toggle (top bar)

Breakdown Screen
  └── Bar chart: nine metrics × per-metric delta years

Trends Screen
  ├── Line chart: weeklyAge over up to 90 days
  └── Line chart: paceOfAging over up to 90 days

About Screen
  └── Explanatory text: metrics, formula, clamp, gate, Monte Carlo

Probe Screen  (Phase 1, accessible from debug menu)
  ├── Scrollable list of raw reader values
  └── Export JSON button
```

---

## Data Flow

```
Samsung Health SDK
       │
       ▼
  Readers (×6)
       │
       ▼
 HealthSyncWorker (WorkManager, daily)
       │
       ▼
 HealthSnapshot (Room entity, one row per day)
       │
       ├──► MetricFunctions (pure, 9 functions)
       │          │
       │          ▼
       │     AgeModel (21-day window → AgeResult)
       │          │
       │          ├──► ViewModels ──► Compose UI
       │          │
       │          └──► GhostDoctorClient (weekly)
       │                    │
       │                    ▼
       │             Lambda / Gemini
       │                    │
       │                    ▼
       │             Ghost Doctor message
       │
       └──► ProbeScreen (raw values + export)
```

---

## Dependency Injection

**Hilt** (`@HiltAndroidApp` on `WatchAgeApp`, `@HiltViewModel` on each ViewModel). `AppModule.kt` (`@Module`, `@InstallIn(SingletonComponent::class)`) provides:
- `AppDatabase` (Room singleton, `@Singleton`)
- `HealthSnapshotDao` (from `AppDatabase`)
- `HealthRepository` binding — `RealHealthRepository` in production, `DemoHealthRepository` in demo mode
- `GhostDoctorClient` (`@Singleton`)
- Repository selection driven by a DataStore Demo Mode preference, injected as a qualifier.

---

## Module / Package Layout

```
app/src/main/java/com/watchage/
├── Evidence.kt                     # all numeric constants
├── MainActivity.kt
├── NavGraph.kt
├── WatchAgeApp.kt                  # @HiltAndroidApp Application class
├── data/
│   ├── HealthRepository.kt         # interface
│   ├── RealHealthRepository.kt
│   ├── DemoHealthRepository.kt
│   ├── db/
│   │   ├── AppDatabase.kt
│   │   ├── HealthSnapshot.kt       # Room entity
│   │   └── HealthSnapshotDao.kt
│   ├── health/
│   │   ├── PermissionManager.kt
│   │   └── readers/
│   │       ├── UserProfileReader.kt
│   │       ├── StepsReader.kt
│   │       ├── SleepReader.kt
│   │       ├── HeartRateReader.kt
│   │       ├── ExerciseReader.kt
│   │       └── BodyCompositionReader.kt
│   └── sync/
│       └── HealthSyncWorker.kt
├── di/
│   └── AppModule.kt                # Hilt @Module
├── engine/
│   ├── MetricFunctions.kt
│   └── AgeModel.kt
├── network/
│   └── GhostDoctorClient.kt
└── ui/
    ├── theme/
    │   ├── Color.kt
    │   └── Theme.kt
    ├── house/
    │   ├── HouseScreen.kt
    │   └── HouseViewModel.kt
    ├── breakdown/
    │   ├── BreakdownScreen.kt
    │   └── BreakdownViewModel.kt
    ├── trends/
    │   ├── TrendsScreen.kt
    │   └── TrendsViewModel.kt
    ├── about/
    │   └── AboutScreen.kt
    └── probe/
        ├── ProbeScreen.kt
        └── ProbeViewModel.kt

app/src/main/assets/
└── demo_data.json                  # 21-day synthetic bundle

app/src/test/java/com/watchage/
└── engine/
    ├── MetricFunctionsTest.kt
    └── AgeModelTest.kt

lambda/ghost_doctor/
├── index.py  (or index.js)
├── template.yaml  (SAM)
└── requirements.txt  (or package.json)
```
