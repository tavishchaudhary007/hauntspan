# Health Connect as a second data source (spec health-connect-source)

Today every health number comes from the Samsung Health Data SDK, so only Galaxy Watch owners get an age. This spec adds
Health Connect (Android's shared health store, filled by Pixel Watch, Fitbit, Garmin Connect, Oura, Withings, Google Fit and
others) as a second source. The engine, the rooms, the screens, Ghost Doctor, Future Self and the watch app do not change: they
keep reading the same `HealthSnapshot` rows.

## HC-1 Source choice
- HC-1.1 Samsung Health first when it is installed and its permissions are granted (today's path, unchanged).
- HC-1.2 Otherwise Health Connect when it is available on the phone and its read permissions are granted.
- HC-1.3 Neither: today's "connect your data" state and demo mode, unchanged.
- HC-1.4 The source in use is shown once in Settings/About ("Data from Samsung Health" or "Data from Health Connect") and logged.
- HC-1.5 Never both mixed in one sync (one source per sync, so a day is never counted twice).

## HC-2 What is read (per room)
| Room metric | Health Connect record | If missing |
|---|---|---|
| Sleep duration | `SleepSessionRecord` (stages when present) | "No data yet" |
| Sleep consistency | `SleepSessionRecord` start and end times | "No data yet" |
| Steps | `StepsRecord` | "No data yet" |
| HR zones low / high (min per week) | `ExerciseSessionRecord` + `HeartRateRecord` samples inside them, same zone rule as today | "No data yet" |
| Strength (min per week) | `ExerciseSessionRecord` of strength types (strength training, weightlifting, calisthenics...) | 0 min when sessions exist, else "No data yet" |
| VO2max | `Vo2MaxRecord` | today's estimate from resting HR (shown "Estimated") |
| Resting HR | `RestingHeartRateRecord` | lowest 5-min mean of `HeartRateRecord` during sleep (today's night rule) |
| Lean mass | `LeanBodyMassRecord` / `WeightRecord`, or `BodyFatRecord` + `WeightRecord` | "No data yet" |
| Night HR spikes (ghosts) | `HeartRateRecord` inside each sleep session, today's spike rule | no ghosts |
- HC-2.1 The same windows as today (steps and sleep per day, 14-day HR, 30-day body, the Trends history length).
- HC-2.2 Age: Health Connect has no birth date, so the age is the one set in the app (today's fallback, 19 until set; the user is asked to set it once).
- HC-2.3 Read only. Heart in a Jar keeps writing its pulse reading as today.

## HC-3 Permissions and privacy
- HC-3.1 Ask only for the read permissions of HC-2, with Health Connect's own screen, and a short line why ("to work out your age from your watch's data").
- HC-3.2 The app's privacy policy activity for Health Connect (required by Google) links the existing privacy text.
- HC-3.3 Data stays on the phone as today. Nothing new is sent anywhere.
- HC-3.4 A denied permission leaves that room "No data yet"; the app never asks again on its own.

## HC-4 Not changed
Engine, evidence values and rules, Samsung path, rooms, Home, Trends, Breakdown, Ghost Doctor, Future Self, watch app, demo mode.

## HC-5 Done when
- Unit tests: source choice; each Health Connect mapper (records in, the same reader data classes out) against fixtures, including empty and partial data; one sync never mixes sources.
- On a phone without Samsung Health (or with it signed out) and Health Connect filled by any app, Home shows an age.
- BUILD_LOG entry with what was verified on a real device and what was not.
