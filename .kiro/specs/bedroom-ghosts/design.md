# Bedroom Ghosts: design

## Files
Package `com.watchage.ghosts`, pure (no Android): `GhostConstants`, `GhostModel` (`Ghost`, `GhostScene`,
`GhostModel.scene`, `GhostMotion`), `GhostMode` (`ArAvailability`, `GhostModeChooser`, `FlatReason`),
`GhostText`.

Android side (not built yet, see tasks):
- `ghosts/ArCheck.kt`: maps `ArCoreApk.checkAvailability` to `ArAvailability`.
- `ui/trends/ghosts/HauntButton.kt`: the Trends button; `GhostsScreen.kt` (route `haunt`), which picks
  AR or flat with `GhostModeChooser`; `GhostCard.kt`; `GhostListView.kt` (the TalkBack list);
  `FlatBedroom.kt` (2D scene); `ArBedroom.kt` (SceneView).
- Manifest: `com.google.ar.core` meta-data value `optional`; `android.hardware.camera.ar`
  uses-feature `required=false`.

## Scene rules
- Spike night = one of `scanNights`. Its ghost uses the night's biggest spike (highest severity, then
  peak). Ghosts are sorted by severity (then peak, then newest) and cut to 7.
- Size = 0.25 m + 0.30 m x severity. Redness = (severity - 0.35) / 0.5, kept 0 to 1. Opacity 0.75, and
  mild ghosts 70 percent of that.
- Position along the 1 m line, -0.5 to 0.5 m, in display order. Rise delay = 300 ms x (number - 1).
- Rise 1.5 s, smoothstep. Bob 3 cm sine, period 3 to 4 s, starting after the rise. Drift 2 cm.
- Reduced motion: rise = 1, bob = 0, drift = 0.

## Mode
`GhostModeChooser.choose(ArAvailability, cameraGranted)`: AR only when ARCore is installed and the
camera is allowed. Otherwise the flat scene with a plain reason.

## Open point
SceneView must work with this project's AGP 8.5.2, Kotlin 2.0.21 and Compose BOM 2024.05. The
`arsceneview` version is chosen after a compatibility check, as was done for Health Connect.
