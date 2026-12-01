# Heart in a Jar: tasks

| # | Task | Status |
|---|------|--------|
| 1 | Spec (requirements, design, tasks) | done |
| 2 | PulseConstants + PulseProcessor + FingerCheck (pure) with property and unit tests | done |
| 3 | PulseSession state machine, torch shutdown, PulseComment, with tests | done |
| 4 | PulseStore (DataStore readings, haptic flag, sat-still flag) + CameraRhrFallback with tests | done |
| 5 | CameraX dependency, PulseCamera (torch, 30 fps, AE/AWB lock, frame stats) | done |
| 6 | Ritual screen: jar, heart, liquid, trace, countdown, result, errors, TalkBack, previews | done |
| 7 | Home icon button + navigation route | done |
| 8 | Health Connect "Save" (optional) | done (1.1.0-alpha07: 1.1.0 stable needs AGP 8.9.1) |
| 9 | Fallback wiring into the age input + Stitched Monster label | done |
| 10 | Phone check: real fingertip readings against the watch, torch off on every exit | todo |

Built notes:
- Spectral-share threshold 0.5: measured noise reaches 0.46, synthetic pulses 0.96 or more. Real
  fingertip signals may sit lower; check on the phone (task 10).
- "Estimated from camera" shows on the ritual screen and the Stitched Monster heart (card and
  TalkBack). Breakdown is out of scope, so its resting heart rate card is not labelled.
- CameraX needs Guava's ListenableFuture on the compile classpath, so `guava-android` was added.
