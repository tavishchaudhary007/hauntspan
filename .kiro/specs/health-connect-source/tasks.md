# Tasks: health-connect-source

- [x] 1. `HealthSource` interface and `SamsungHealthSource` wrapping today's readers; `syncFromHealth` uses it. Samsung reader code unchanged.
- [x] 2. Pure rules (`HealthCalc`: sleep, SRI, steps, zones, strength, VO2max, resting HR, lean mass, workout HR) with fixture tests (`HealthCalcTest`, 9).
- [x] 3. `HealthConnectSource` (paged reads, time filters, steps aggregated per day, fails soft, `canRead` guard).
- [x] 4. `HealthSourceChooser` + `PermissionManager` (Samsung first, else Health Connect with the 4 core permissions); one source per sync; source logged (`HealthSync`) and shown in About ("Data from").
- [x] 5. Permissions: manifest read permissions + background read; Health Connect permission screen from "Grant access" when Samsung is missing or refused (the rationale and privacy alias were already there).
- [ ] 6. On-device check on a phone where Health Connect has data from a non-Samsung app (not possible here).
