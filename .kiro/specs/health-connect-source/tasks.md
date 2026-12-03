# Tasks: health-connect-source (waiting for the user's OK)

- [ ] 1. `HealthSource` interface and `SamsungHealthSource` wrapping today's readers; `syncFromHealth` uses it. No behaviour change (existing tests stay green).
- [ ] 2. Pure Health Connect mappers (sleep, steps, zones, strength, VO2max, resting HR, lean mass, night spikes) with fixture tests.
- [ ] 3. `HealthConnectSource` (reads with paging and time filters) on top of the mappers.
- [ ] 4. `HealthSourceChooser` + `PermissionManager` inputs; one source per sync; source logged and shown in About.
- [ ] 5. Permissions: manifest read permissions, rationale/privacy activity alias, request on the connect step, background-read permission for the daily worker.
- [ ] 6. Targeted tests, APK build, secret scan, BUILD_LOG (verified vs not), commits in logical groups.
