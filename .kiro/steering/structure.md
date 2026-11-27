# Structure Steering — Hauntspan

## Module Layout

```
watch/
├── app/
│   ├── libs/                          # Samsung Health SDK .aar (not in VCS)
│   ├── src/
│   │   ├── main/
│   │   │   ├── assets/
│   │   │   │   └── demo_data.json     # 21-day synthetic HealthSnapshot bundle
│   │   │   ├── java/com/watchage/
│   │   │   │   ├── Evidence.kt        # ALL numeric constants — single source of truth
│   │   │   │   ├── MainActivity.kt
│   │   │   │   ├── NavGraph.kt
│   │   │   │   ├── WatchAgeApp.kt     # Hilt @HiltAndroidApp Application class
│   │   │   │   ├── data/
│   │   │   │   │   ├── db/
│   │   │   │   │   │   ├── AppDatabase.kt
│   │   │   │   │   │   ├── HealthSnapshot.kt      # Room @Entity
│   │   │   │   │   │   └── HealthSnapshotDao.kt   # Room @Dao
│   │   │   │   │   ├── health/
│   │   │   │   │   │   ├── PermissionManager.kt
│   │   │   │   │   │   └── readers/
│   │   │   │   │   │       ├── UserProfileReader.kt
│   │   │   │   │   │       ├── StepsReader.kt
│   │   │   │   │   │       ├── SleepReader.kt
│   │   │   │   │   │       ├── HeartRateReader.kt
│   │   │   │   │   │       ├── ExerciseReader.kt
│   │   │   │   │   │       └── BodyCompositionReader.kt
│   │   │   │   │   ├── sync/
│   │   │   │   │   │   └── HealthSyncWorker.kt    # WorkManager worker
│   │   │   │   │   ├── HealthRepository.kt        # interface
│   │   │   │   │   ├── RealHealthRepository.kt
│   │   │   │   │   └── DemoHealthRepository.kt
│   │   │   │   ├── engine/
│   │   │   │   │   ├── MetricFunctions.kt         # nine pure top-level functions
│   │   │   │   │   └── AgeModel.kt                # AgeResult + Monte Carlo
│   │   │   │   ├── network/
│   │   │   │   │   └── GhostDoctorClient.kt       # OkHttp Lambda POST
│   │   │   │   ├── di/
│   │   │   │   │   └── AppModule.kt               # Hilt @Module
│   │   │   │   └── ui/
│   │   │   │       ├── theme/
│   │   │   │       │   ├── Theme.kt
│   │   │   │       │   └── Color.kt
│   │   │   │       ├── probe/
│   │   │   │       │   ├── ProbeScreen.kt
│   │   │   │       │   └── ProbeViewModel.kt
│   │   │   │       ├── house/
│   │   │   │       │   ├── HouseScreen.kt
│   │   │   │       │   └── HouseViewModel.kt
│   │   │   │       ├── breakdown/
│   │   │   │       │   ├── BreakdownScreen.kt
│   │   │   │       │   └── BreakdownViewModel.kt
│   │   │   │       ├── trends/
│   │   │   │       │   ├── TrendsScreen.kt
│   │   │   │       │   └── TrendsViewModel.kt
│   │   │   │       └── about/
│   │   │   │           └── AboutScreen.kt
│   │   │   ├── res/
│   │   │   └── AndroidManifest.xml
│   │   └── test/
│   │       └── java/com/watchage/
│   │           └── engine/
│   │               ├── MetricFunctionsTest.kt
│   │               └── AgeModelTest.kt
│   └── build.gradle.kts
├── lambda/
│   └── ghost_doctor/
│       ├── index.py                   # Lambda handler
│       └── template.yaml              # SAM deployment config
├── .kiro/
│   ├── specs/
│   │   ├── requirements.md
│   │   ├── design.md
│   │   └── tasks.md
│   ├── steering/
│   │   ├── product.md
│   │   ├── tech.md
│   │   └── structure.md               # this file
│   └── hooks/
│       └── on-save.json
├── build.gradle.kts                   # root — Java 17 toolchain
├── settings.gradle.kts
├── gradle.properties
└── local.properties                   # GHOST_DOCTOR_URL= (not in VCS)
```

## Package Conventions

Base package: `com.watchage`

| Sub-package | Contents |
|---|---|
| `com.watchage` | `Evidence.kt`, `MainActivity`, `NavGraph`, `WatchAgeApp` |
| `com.watchage.data.db` | Room entity, DAO, AppDatabase |
| `com.watchage.data.health` | `PermissionManager` |
| `com.watchage.data.health.readers` | One reader class per Samsung Health data type |
| `com.watchage.data.sync` | `HealthSyncWorker` |
| `com.watchage.data` | `HealthRepository` interface, Real + Demo implementations |
| `com.watchage.engine` | `MetricFunctions`, `AgeModel`, `AgeResult` |
| `com.watchage.network` | `GhostDoctorClient` |
| `com.watchage.di` | Hilt modules |
| `com.watchage.ui.theme` | `Theme.kt`, `Color.kt` |
| `com.watchage.ui.probe` | Probe screen + ViewModel |
| `com.watchage.ui.house` | House screen + ViewModel |
| `com.watchage.ui.breakdown` | Breakdown screen + ViewModel |
| `com.watchage.ui.trends` | Trends screen + ViewModel |
| `com.watchage.ui.about` | About screen |

## Evidence.kt — Single Numeric Source of Truth

**Rule**: Every bare numeric literal in production Kotlin code (outside `Evidence.kt` and test files) is a build failure.

`Evidence.kt` is a top-level Kotlin file at `com.watchage.Evidence` containing only `const val` declarations. Each constant must have:
1. A descriptive name in `SCREAMING_SNAKE_CASE`
2. A KDoc comment with either a citation (paper, dataset, standard) or the label `"design choice"`

Example:
```kotlin
/** WHOOP sleep performance target. Design choice: matches WHOOP's "optimal" threshold. */
const val SLEEP_DURATION_TARGET_HOURS = 8.0

/** Jurca et al. (2005) VO2max regression intercept for sedentary males. */
const val JURCA_VO2MAX_INTERCEPT = 56.363
```

## Naming Conventions

- **Screens**: `<Name>Screen.kt` — `@Composable fun <Name>Screen(...)`
- **ViewModels**: `<Name>ViewModel.kt` — `class <Name>ViewModel @HiltViewModel`
- **Readers**: `<DataType>Reader.kt` — `class <DataType>Reader`
- **Entities**: PascalCase data class with `@Entity` annotation
- **DAOs**: `<Entity>Dao.kt` — interface with `@Dao`
- **Constants**: `SCREAMING_SNAKE_CASE` in `Evidence.kt`
- **Metric functions**: camelCase, suffix `Years` (e.g. `sleepDurationYears`, `stepsYears`)

## What Goes Where

| Concern | File |
|---|---|
| Any number used in a formula | `Evidence.kt` |
| Health data fetching | `data/health/readers/` |
| DB persistence | `data/db/` |
| Background scheduling | `data/sync/HealthSyncWorker.kt` |
| Pure math / formulas | `engine/MetricFunctions.kt`, `engine/AgeModel.kt` |
| HTTP to Lambda | `network/GhostDoctorClient.kt` |
| Compose UI | `ui/<screen>/` |
| DI wiring | `di/AppModule.kt` |
| App-level config | `local.properties` (not VCS) |
| Gemini API key | Lambda env var only — never in this repo |
