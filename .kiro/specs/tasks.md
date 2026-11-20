# Watch Age — Phase Checklist

> Track implementation progress. Check off each item when it is merged and all its gates pass.
> **Gate rule**: a phase's gate item must be ✅ before the next phase begins.

---

## Phase 1 · Data Layer + Probe Screen

### Setup
- [ ] `app/libs/samsung-health-data-sdk-1.1.0.aar` present (placed manually — not in VCS)
- [ ] `app/build.gradle.kts` declares `.aar` as `fileTree` dependency
- [ ] `AndroidManifest.xml` declares required Samsung Health permissions

### Permission Flow
- [ ] `PermissionManager.kt` created
- [ ] All required data types requested: user profile, steps, sleep, heart rate, exercise, body composition
- [ ] Denial handled gracefully (explanation shown, no crash)

### Readers
- [ ] `UserProfileReader.kt` — reads age, sex, height, weight
- [ ] `StepsReader.kt` — reads daily step count
- [ ] `SleepReader.kt` — reads sleep session start/end times and duration
- [ ] `HeartRateReader.kt` — reads resting HR and HR samples
- [ ] `ExerciseReader.kt` — reads exercise sessions with HR zone minutes and VO2max
- [ ] `BodyCompositionReader.kt` — reads lean body mass / body fat

### Database
- [ ] `HealthSnapshot.kt` entity created (all nine metric fields + date)
- [ ] `HealthSnapshotDao.kt` DAO created (upsert, query last N days)
- [ ] `AppDatabase.kt` Room database created

### Sync
- [ ] `HealthSyncWorker.kt` created (WorkManager, daily schedule)
- [ ] Worker calls all readers → maps to `HealthSnapshot` → upserts via DAO

### Probe Screen
- [ ] `ProbeScreen.kt` composable created
- [ ] Shows raw values from all readers in a scrollable list
- [ ] Export JSON button writes snapshot and triggers share intent
- [ ] `ProbeViewModel.kt` created

### Navigation
- [ ] `MainActivity.kt` created (`@AndroidEntryPoint`)
- [ ] `NavGraph.kt` created with Probe as sole destination (Phase 1)
- [ ] App launches, requests permissions, navigates to Probe screen

### 🚦 Phase 1 Gate
- [ ] All readers return data on a real device with paired Galaxy Watch
- [ ] Probe screen displays values and export works
- [ ] No crash on permission denial

---

## Phase 2 · Metrics Engine

### Evidence
- [ ] `Evidence.kt` created with all numeric constants
- [ ] Every constant has a KDoc citation or `"design choice"` label
- [ ] Constants cover: sleep target, SRI weights, steps referent, HR zone targets, strength target, VO2max Jurca coefficients, resting HR target, lean mass referent, metric weights

### Metric Functions
- [ ] `MetricFunctions.kt` created
- [ ] `sleepDurationYears(hoursSlept: Double): Double`
- [ ] `sleepConsistencyYears(sri: Double): Double` — SRI = 100 → 0 delta
- [ ] `stepsYears(avgDailySteps: Double): Double`
- [ ] `hrZone1to3Years(weeklyMinutes: Double): Double`
- [ ] `hrZone4to5Years(weeklyMinutes: Double, hrMax: Int): Double` — HRmax rule applied
- [ ] `strengthYears(weeklyMinutes: Double): Double`
- [ ] `vo2maxYears(vo2max: Double?): Double` — Jurca fallback if null
- [ ] `restingHrYears(restingHr: Double): Double`
- [ ] `leanMassYears(leanMassKg: Double?): Double` — missing-metric rule if null
- [ ] Zero Android imports in this file

### Unit Tests
- [ ] `MetricFunctionsTest.kt` created
- [ ] SRI = 100 → delta = 0
- [ ] SRI = 0 → delta = max positive
- [ ] Steps at referent (10 000/day) → delta ≈ 0
- [ ] VO2max absent → Jurca estimate, no crash
- [ ] Lean mass absent → missing-metric rule, no crash
- [ ] HR zones 4–5 > 300 min/week → result clamped, no overflow
- [ ] Resting HR = 60 → delta ≈ 0

### 🚦 Phase 2 Gate
- [ ] `.\gradlew testDebugUnitTest` — all MetricFunctionsTest cases green
- [ ] Zero magic numbers in `MetricFunctions.kt` (grep confirms)

---

## Phase 3 · Age Model

### Age Model
- [ ] `AgeResult` data class created (weeklyAge, rangeLow, rangeHigh, paceOfAging, perMetricYears, notableEvents)
- [ ] `Insufficient` sealed result returned when < 21 days available
- [ ] `AgeModel.kt` created — accepts `List<HealthSnapshot>`, returns `AgeResult`
- [ ] `years = 10 × ln(metric_ratio)` formula implemented
- [ ] Cluster overlap rule applied
- [ ] ±10-year clamp applied
- [ ] Monte Carlo simulation produces ordered range (rangeLow ≤ rangeHigh)

### Unit Tests
- [ ] `AgeModelTest.kt` created
- [ ] Clamp at +10 years
- [ ] Clamp at −10 years
- [ ] `Insufficient` with < 21 days input
- [ ] Monte Carlo range is ordered (low ≤ high)

### 🚦 Phase 3 Gate
- [ ] `.\gradlew testDebugUnitTest` — all AgeModelTest cases green

---

## Phase 4 · Ghost Doctor Backend

### Lambda
- [ ] `lambda/ghost_doctor/index.py` (or `index.js`) created
- [ ] Accepts POST `{ age, range, pace, perMetricYears, notableEvents }`
- [ ] Calls `gemini-2.0-flash` (fallback: `gemini-1.5-flash`)
- [ ] Returns `{ message: string }` ≤ 300 words, creepy ghost-doctor tone
- [ ] Gemini API key read from Lambda env var `GEMINI_API_KEY` only

### Deployment
- [ ] `lambda/ghost_doctor/template.yaml` (SAM) created
- [ ] IAM role defined (least privilege — Gemini API call only, no VPC)
- [ ] API Gateway HTTP endpoint defined
- [ ] Endpoint URL recorded in `local.properties` as `GHOST_DOCTOR_URL`

### App Network Client
- [ ] `GhostDoctorClient.kt` created (OkHttp)
- [ ] Endpoint URL read from `BuildConfig.GHOST_DOCTOR_URL`
- [ ] Sends summary JSON, returns `String` (the message)
- [ ] No `GEMINI_API_KEY` anywhere in `app/` tree

### Demo & Fallback
- [ ] `demo_data.json` created in `app/src/main/assets/` (21 days, all nine metrics)
- [ ] `DemoHealthRepository.kt` loads and parses `demo_data.json`
- [ ] `HealthRepository` interface and `RealHealthRepository` created
- [ ] Demo Mode toggle wired to DataStore preference

### 🚦 Phase 4 Gate
- [ ] Lambda deployed and returns a valid message for a test payload
- [ ] `GhostDoctorClient` returns message in app (Demo Mode or real data)
- [ ] No API key in app source (grep confirms)

---

## Phase 5 · Haunted House UI

### Theme
- [ ] `Color.kt` created — deep blacks, muted greens, amber accents
- [ ] `Theme.kt` created — dark `MaterialTheme` applied to entire app

### Screens
- [ ] `HouseScreen.kt` — weeklyAge, range, paceOfAging, nine room tiles, Ghost Doctor dialog
- [ ] `HouseViewModel.kt` — collects from `HealthRepository`, triggers Ghost Doctor weekly
- [ ] `BreakdownScreen.kt` — bar chart of nine metric deltas
- [ ] `BreakdownViewModel.kt`
- [ ] `TrendsScreen.kt` — line chart of weeklyAge and paceOfAging (up to 90 days)
- [ ] `TrendsViewModel.kt`
- [ ] `AboutScreen.kt` — explains metrics, formula, clamp, gate, Monte Carlo
- [ ] Bottom navigation bar (House → Breakdown → Trends → About)
- [ ] Demo Mode toggle visible in top bar or Settings

### Full Navigation
- [ ] `NavGraph.kt` updated with all five destinations (Probe + four main screens)
- [ ] Bottom nav wired and functional

### 🚦 Phase 5 Gate
- [ ] All four main screens render without crash
- [ ] Bottom navigation works
- [ ] Ghost Doctor dialog appears on House screen (Demo Mode)
- [ ] Dark theme applied throughout

---

## Phase 6 · Polish & Verification

### DI
- [ ] `WatchAgeApp.kt` (`@HiltAndroidApp`) created
- [ ] `AppModule.kt` (Hilt `@Module`) wires all dependencies
- [ ] All ViewModels annotated `@HiltViewModel`

### Code Quality
- [ ] `.\gradlew lint` — zero errors
- [ ] Grep: zero bare numeric literals in production `.kt` outside `Evidence.kt`
- [ ] Grep: zero `GEMINI_API_KEY` occurrences in `app/` tree

### Final Build & Tests
- [ ] `.\gradlew testDebugUnitTest` — all MetricFunctionsTest and AgeModelTest cases green
- [ ] `.\gradlew assembleDebug` — APK builds clean, no errors

### On-Save Hook
- [ ] `.kiro/hooks/on-save.json` created and runs `testDebugUnitTest` on `*.kt` save

### 🚦 Phase 6 Gate (ship condition)
- [ ] All items above checked
- [ ] APK installs and runs on a real Android device with paired Galaxy Watch
- [ ] Demo Mode works without Samsung Health data
- [ ] Ghost Doctor returns response within 5 seconds on real network
