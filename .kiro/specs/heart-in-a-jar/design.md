# Heart in a Jar: design

## Files
Package `com.watchage.pulse` (pure, no Android):
- `PulseConstants.kt`: every threshold (HJ-3.8).
- `PulseProcessor.kt`: resample, detrend, bandpass, peaks, FFT, agreement, confidence (HJ-3.3-3.5).
- `FingerCheck.kt`: per-frame finger state, and motion from frame-to-frame jumps (HJ-3.6).
- `PulseSession.kt`: the ritual state machine. Feeds frames, runs the countdown, restarts on motion,
  turns the torch off through a `Torch` interface on every way out (HJ-3.7), ends in a result.
- `PulseComment.kt`: the Ghost Doctor line by bpm (HJ-2.6).
- `CameraRhrFallback.kt`: when a camera reading may stand in for resting heart rate (HJ-5.3).

Android side:
- `pulse/PulseCamera.kt`: CameraX binding (back camera, ImageAnalysis 30 fps, smallest size, torch,
  AE/AWB lock after 1 s via Camera2 interop), frame stats from the YUV planes.
- `pulse/PulseStore.kt`: readings in DataStore (Gson JSON list, newest 20), haptic on/off,
  "sat still" confirmation. Hilt singleton.
- `pulse/HealthConnectWriter.kt`: optional HeartRateRecord write (HJ-5.2).
- `ui/pulse/HeartJarScreen.kt` + `HeartJarViewModel.kt`: the ritual screen; jar, heart, liquid,
  trace, countdown, result, errors, previews.
- `ui/pulse/JarIcon.kt`: the Home button (HJ-1), with its preview.
- `res/drawable/ic_heart_jar.xml`: the jar and heart vector.

## Signal path
```
YUV frame -> centre 40% region -> mean red, mean Y, spread -> FingerCheck
  -> PulseSession (timestamped samples) -> PulseProcessor after 25 s -> bpm + confidence
```
Red from YUV per pixel: R = Y + 1.402 (V - 128), averaged over a sub-sampled grid (every 4th pixel),
so a frame costs about 5,000 reads.

## Processing (PulseProcessor)
1. Drop samples before 3 s. Need at least 10 s left.
2. Resample to 30 Hz by linear interpolation over the real timestamps.
3. Detrend: subtract a 1.5 s centred moving average.
4. Bandpass 0.7-3.5 Hz: two-pole Butterworth high-pass then low-pass, run forward and backward
   (zero phase).
5. Peaks: local maxima above 0.3 x the robust amplitude, at least 60/210 s apart. Intervals outside
   42-210 bpm, or more than 30% from the median interval, are invalid.
6. FFT: zero-padded radix-2 FFT, strongest bin in 0.7-3.5 Hz, refined by parabolic interpolation.
7. Agree within 8 bpm: bpm = 60 / median valid interval. Confidence Good when at least 70% of
   intervals are valid and their spread (MAD / median) is under 8%; Fair at 50% and 15%; else Poor.
   Also Poor when the spectral peak (with its harmonic) holds less than 50% of the band's power.

## Session (PulseSession)
States: Idle, NeedsFinger (+ reason), Measuring (elapsed, beats), Result, Failed (reason).
- The 25 s clock starts on the first frame with a finger. Losing the finger for more than 1 s, or a
  motion jump, restarts it with the reason shown.
- Hard cap: 40 s from start, whatever the state; then Failed and torch off.
- `stop()` (cancel, leaving, error, finish) always calls `Torch.off()` once.
- Beat events for the heart animation and haptics come from a live peak detector over the last
  4 s of the filtered signal.

## Fallback (HJ-5.3)
`RealHealthRepository` passes its snapshots through `CameraRhrFallback.apply(snapshots, reading,
confirmed, now)`: if no snapshot in the last 7 days has `restingHrBpm`, and the newest Good or Fair
camera reading is under 7 days old and confirmed, the newest snapshot gets that bpm as
`restingHrBpm`, in memory only. The age maths are unchanged. `PulseStore.fallbackActive` tells
the Stitched Monster to add "estimated from camera" to the heart's card and TalkBack label; its
heart already beats at the age model's resting rate.

## Safety
Torch off in `PulseSession.stop()`, `DisposableEffect` on leaving, lifecycle pause, and the 40 s cap.
Thermal status from `PowerManager.currentThermalStatus` (API 29) shows the warm-phone warning.
