# Tasks (ar-solid)

- [x] 1. `ghosts/ArLog.kt` (debug-only measurement, unit-tested by `ArLogTest`), wired into `ArBedroom` (session callbacks, every frame,
      hit tests, placement, one summary when the screen is left) and `GhostsScreen` (availability and permission). Plane count read every
      10th frame in debug only.
- [ ] 2. The user's 10 runs (5 good light, 5 dim). Read `adb logcat -s HauntspanAR` into the table (AS-2).
- [ ] 3. Plan the fixes from the table, get approval.
- [ ] 4. Build the approved fixes, one commit each, BUILD_LOG.
- [ ] 5. The same 10 runs again; before and after table.
