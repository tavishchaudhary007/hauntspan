# AR that feels rock solid (Bedroom Ghosts)

User request 3 Dec: the AR works sometimes and barely at other times. Diagnose first, then fix. Approved: "build the logging first".

## Requirements

- AS-1 Measure (debug builds only): `[ar]` lines (logcat tag `HauntspanAR`) for availability and camera permission, session created,
  resumed, paused and failed (with stack), every camera TrackingState and TrackingFailureReason change, plane count and time to the
  first plane, each hit test (kind, trackable state, distance), anchor state changes, frame rate and the longest frame gap every 5 s,
  thermal state, and one SUMMARY line per AR visit. Silent in release builds. No frames, faces or health data in the log.
- AS-2 The user runs 5 visits in good light and 5 in dim light; the assistant reads the 10 SUMMARY lines and their detail into a table:
  what failed, how often, and the cause.
- AS-3 Fixes (after AS-2, aimed at the causes found; each checked): availability with requestInstall and a clear message; config (focus
  AUTO, depth AUTOMATIC when supported, light estimation, planes, instant placement); place only while TRACKING with a valid hit,
  coaching from the real failure reason (INITIALIZING has its own line); recovery (hide or freeze when lost, re-anchor, restore, no
  stuck state); lifecycle (no double sessions, session kept across List view); performance (sprites built once off the main thread,
  no per-frame allocation, other heavy work paused); fallback to the flat bedroom when AR cannot start or track within a set time.
- AS-4 Verify: the same 10 runs again, before and after table (success rate, time to first placement, tracking losses and recovery, FPS).
- Not touched: the lab call, Ghost Doctor, watch code.

## Diagnosis from reading the code (3 Dec, before measuring)

- SceneView arsceneview 2.2.1 (ARCore + Filament), back camera, `ARScene` in `ArBedroom.kt`.
- `requestInstall` is never called; "APK too old" and "not installed" both end on the flat scene; any error in the check reads "can't do AR".
- No `onSessionFailed`: a session that cannot start leaves a black camera with no message.
- A tap with no hit, or before the first frame, does nothing and says nothing.
- The hint shows "tracking lost" for INITIALIZING at the start, before anything was tracked.
- `planeFound` counts only upward horizontal planes, so the "tap" hint may never show on soft beds.
- Nothing hides, freezes or re-anchors the ghosts when tracking is lost.
- Sprites are decoded and tinted on the main thread at placement; every frame allocates Positions per ghost; the plane scan runs every frame before placement.
- "List view" and back rebuilds the whole session.
