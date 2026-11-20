# Tech Steering — Watch Age

## Language & Runtime
- **Kotlin** only — no Java source files in `app/src/main`
- **Jetpack Compose** for all UI — no XML layouts
- **minSdk 29** (Android 10), **targetSdk 35**
- **Java 17 toolchain** (Gradle `jvmToolchain(17)`)
- **No emulator support required** — real device only

## Core Libraries
| Library | Version | Purpose |
|---|---|---|
| Jetpack Compose BOM | latest stable | UI toolkit |
| Room | 2.6.x | Local SQLite database |
| WorkManager | 2.9.x | Background sync scheduling |
| Samsung Health Data SDK | 1.1.0 | Health data access (`.aar`) |
| Hilt | 2.51.x | Dependency injection |
| OkHttp | 4.12.x | Lambda HTTP client |
| Kotlin Coroutines | 1.8.x | Async/Flow |
| Navigation Compose | 2.7.x | Screen navigation |

## Samsung Health SDK
- SDK is **not redistributable** — `.aar` goes in `app/libs/` and is never committed to source control
- Use **read-only, developer mode** — no write permissions
- Required data types: user profile, steps, sleep, heart rate, exercise, body composition
- Minimum SDK version: `1.1.0` (`samsung-health-data-sdk-1.1.0.aar`)

## Backend
- **One AWS Lambda** (Python 3.12 or Node.js 20) holds the Gemini API key
- Lambda calls `gemini-2.0-flash` (or `gemini-1.5-flash` as fallback)
- App sends only a small summary JSON — never raw health data
- Lambda endpoint URL stored in `BuildConfig` via `local.properties` — **never hardcoded**
- Gemini API key lives only in Lambda environment variables — **never in the app**

## Architecture Pattern
- **MVVM** with Repository pattern
- Single-activity with Compose Navigation
- Unidirectional data flow: DAO → Repository → ViewModel → Compose UI
- `HealthRepository` interface with `RealHealthRepository` and `DemoHealthRepository` implementations

## Code Quality Rules
- All numeric coefficients live exclusively in `Evidence.kt` — no magic numbers anywhere else
- Every constant in `Evidence.kt` carries a citation or `"design choice"` label
- Lint must pass clean (`./gradlew lint`)
- Unit tests cover all nine metric functions and the AgeModel

## Build Variants
- `debug`: uses demo data by default if Samsung Health is unavailable
- `release`: requires real Samsung Health connection; ProGuard enabled

## Key Constraints
- Never invent coefficients — cite every number
- Never embed the Gemini API key in the app
- No network calls from the app except to the Lambda endpoint
- Room database stays on-device — no cloud sync of health data
