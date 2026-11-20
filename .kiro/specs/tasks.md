# Watch Age — Task Checklist

Six phases, executed in order. A phase must pass its own tests before the next begins.

---

## Phase 1 — Data Layer + Probe Screen

| # | Task | Status |
|---|------|--------|
| 1.1 | Scaffold Gradle project (settings, root build, app build) | ✅ |
| 1.2 | Create AndroidManifest.xml with INTERNET + Samsung Health permissions | ✅ |
| 1.3 | Create WatchAgeApp (@HiltAndroidApp) and MainActivity | ✅ |
| 1.4 | Add Samsung Health SDK .aar to app/libs and wire dependency | ✅ |
| 1.5 | Implement PermissionManager for all six Samsung Health data types | ✅ |
| 1.6 | Implement data readers: UserProfile, Steps, Sleep, HeartRate, Exercise, BodyComposition | ✅ |
| 1.7 | Create Room entity (HealthSnapshot), DAO, and AppDatabase | ✅ |
| 1.8 | Create HealthSyncWorker (WorkManager) to fetch and persist snapshots | ✅ |
| 1.9 | Create HealthRepository interface, RealHealthRepository, DemoHealthRepository | ✅ |
| 1.10 | Wire Hilt AppModule (database, DAO, repository bindings) | ✅ |
| 1.11 | Create Evidence.kt with all numeric constants (cited) | ✅ |
| 1.12 | Build ProbeScreen + ProbeViewModel (raw data display, JSON export) | ✅ |
| 1.13 | Create NavGraph.kt with Probe as sole destination | ✅ |
| 1.14 | Bundle 21-day synthetic demo_data.json asset | ✅ |
| 1.15 | Verify Phase 1: app installs, permissions granted, Probe screen shows data | ⬜ |

---

## Phase 2 — Metrics Engine

| # | Task | Status |
|---|------|--------|
| 2.1 | Implement nine pure metric functions in MetricFunctions.kt | ✅ |
| 2.2 | Implement Jurca VO2max fallback and HRmax rule | ✅ |
| 2.3 | Implement missing-metric rule (clamp, skip, or penalise) | ✅ |
| 2.4 | Write MetricFunctionsTest.kt (all nine functions, synthetic inputs) | ✅ |
| 2.5 | Verify Phase 2: all unit tests pass | ✅ |

---

## Phase 3 — Age Model

| # | Task | Status |
|---|------|--------|
| 3.1 | Implement AgeModel.kt: AgeResult + weighted sum + ±10-year clamp | ✅ |
| 3.2 | Implement Monte Carlo uncertainty range (p10 / p90) | ✅ |
| 3.3 | Implement 21-day data gate (return Insufficient when < 21 days) | ✅ |
| 3.4 | Write AgeModelTest.kt (clamp, insufficient, range ordering, pace) | ✅ |
| 3.5 | Verify Phase 3: all unit tests pass | ✅ |

---

## Phase 4 — Ghost Doctor (Lambda + Network)

| # | Task | Status |
|---|------|--------|
| 4.1 | Create Lambda handler (index.py, Python 3.12): read GEMINI_API_KEY from env, call gemini-2.0-flash (fallback: gemini-1.5-flash), return ghost-doctor narration | ✅ |
| 4.2 | Create SAM template (template.yaml) for Lambda + HTTP endpoint | ✅ |
| 4.3 | Implement GhostDoctorClient.kt (OkHttp POST to BuildConfig.GHOST_DOCTOR_URL) | ✅ |
| 4.4 | Store Lambda URL in local.properties; expose via BuildConfig | ✅ |
| 4.5 | Verify Phase 4: Ghost Doctor returns a response within 5 seconds | ✅ |

---

## Phase 5 — Haunted House UI

| # | Task | Status |
|---|------|--------|
| 5.1 | Create Compose theme (Color.kt, Theme.kt) — dark haunted-house palette | ✅ |
| 5.2 | Build HouseScreen + HouseViewModel (animated haunted house, nine rooms) | ✅ |
| 5.3 | Build BreakdownScreen + BreakdownViewModel (per-metric bar chart) | ✅ |
| 5.4 | Build TrendsScreen + TrendsViewModel (weekly age line chart) | ✅ |
| 5.5 | Build AboutScreen (metrics explanation, caveats, not-medical-advice notice) | ✅ |
| 5.6 | Update NavGraph.kt with all five destinations and bottom navigation bar | ✅ |
| 5.7 | Integrate Ghost Doctor speech-bubble dialog into HouseScreen | ✅ |
| 5.8 | Add Demo Mode toggle (switches repository binding at runtime) | ✅ |
| 5.9 | Verify Phase 5: haunted house renders at 60 fps, all screens navigate correctly | ✅ |

---

## Phase 6 — Final Verification

| # | Task | Status |
|---|------|--------|
| 6.1 | Run `.\gradlew testDebugUnitTest` — zero failures | ⬜ |
| 6.2 | Run `.\gradlew lint` — zero errors | ⬜ |
| 6.3 | Grep production Kotlin for bare numeric literals outside Evidence.kt — zero hits | ⬜ |
| 6.4 | Confirm GEMINI_API_KEY does not appear anywhere in app/ source | ⬜ |
| 6.5 | Run `.\gradlew assembleDebug` — APK builds clean | ⬜ |
| 6.6 | Install APK on real device; complete all three user journeys (first launch, main experience, demo mode) | ⬜ |
