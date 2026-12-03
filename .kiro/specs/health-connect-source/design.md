# Design: health-connect-source

## Today
`RealHealthRepository.syncFromHealth` takes the Samsung `HealthDataStore` from `PermissionManager` and calls six readers
(`UserProfileReader`, `StepsReader`, `SleepReader`, `HeartRateReader`, `ExerciseReader`, `BodyCompositionReader`). They return
plain data classes (`SleepData`, `SleepHistory`, `HeartRateData`, `HrReading`, `ExerciseData`, `DailyExercise`, `BodyCompositionData`),
which the repository turns into `HealthSnapshot` rows. Nothing above the repository knows about Samsung.

## Change
1. `HealthSource` interface with exactly what `syncFromHealth` calls today:
   `profile()`, `dailySteps(start, end)`, `sleep(window)`, `dailySleep(window)`, `sleepHistory(window)`, `heartRate(window, age)`,
   `heartRateRange(start, end)`, `exercise(age, restingHr)`, `dailyExercise(window, age, restingHr)`, `body(window)`, `dailyBody(window)`.
   Same return types as today.
2. `SamsungHealthSource`: wraps the existing readers one to one (no change to their code).
3. `HealthConnectSource`: reads the records of HC-2 with `HealthConnectClient.readRecords` (paged, time-range filters) and fills the
   same data classes. The pure parts (records to data classes: sleep stages to hours, zone minutes, strength filter, lean mass from
   weight and body fat, the night spike rule) are separate functions so they are unit-tested without Android.
4. `HealthSourceChooser` (pure): Samsung installed and granted -> Samsung; else Health Connect available and granted -> Health Connect;
   else none. `PermissionManager` reports the inputs.
5. `syncFromHealth` asks the chooser once per sync and uses that one source for the whole sync (HC-1.5).
6. Permissions: a Health Connect permission request through `PermissionController.createRequestPermissionResultContract()` on the
   existing "connect your data" step when Samsung is not there; manifest read permissions for the HC-2 types and the
   `ACTION_SHOW_PERMISSIONS_RATIONALE` / privacy activity alias Health Connect requires.

## Risks
- Data quality differs by brand: zone minutes need HR samples during workouts (Fitbit writes them, some apps do not); VO2max is
  rarely written (falls back to today's estimate); lean mass only with a smart scale.
- `connect-client` is 1.1.0-alpha07 here (1.1.0 stable needs AGP 8.9.1): alpha APIs may change; the reads used are the stable 1.0 ones.
- Health Connect limits background reads (needs the background-read permission on Android 14+); the daily `HealthSyncWorker`
  asks for `READ_HEALTH_DATA_IN_BACKGROUND`, otherwise sync runs when the app opens.
- I cannot test a non-Samsung watch here; the device check needs a phone where Health Connect has data from another app.
