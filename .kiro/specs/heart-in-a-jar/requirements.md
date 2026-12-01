# Heart in a Jar: requirements

v1, 29 Nov 2026. Lets anyone measure their pulse with no watch, using the phone's rear camera and
flash (fingertip photoplethysmography, "PPG"). Framed as a Frankenstein lab ritual.

Unchanged: Breakdown, Trends, About, the portrait, the watch app, and the age maths (except the
labelled fallback in HJ-5.3). On Home only the icon button is added. No network code in this feature.

## HJ-1 Entry point on Home
- HJ-1.1 A small circular icon button at the top right of Home: 40 dp circle, 48 dp touch target,
  dark glass fill, a thin stitched rim, and a tiny red heart inside a jar (vector drawable).
- HJ-1.2 The heart glows faintly and beats about once a second. Static with animations off or
  battery saver on (same rule as the ray backdrop).
- HJ-1.3 contentDescription "Check your pulse with the camera".
- HJ-1.4 Nothing else on Home changes.

## HJ-2 The ritual screen
- HJ-2.1 Title "Heart in a Jar" in MonsterDisplay. Instructions in LabNotes: "Rest a fingertip over
  the back camera and flash. Keep still. Don't press hard."
- HJ-2.2 Asks for CAMERA with the rationale "The lab needs your camera to see blood move. Nothing is
  recorded or sent anywhere." If denied, a button opens the app's settings.
- HJ-2.3 No camera preview. Instead a glass jar holding a stitched heart, with a green ghostly pulse
  trace drawn live along the bottom.
- HJ-2.4 While measuring: the jar fills with red liquid as progress, the heart beats on each detected
  beat, a light haptic tick on each beat, and a countdown.
- HJ-2.5 Result: a large BPM number, a confidence label (Good, Fair, Poor), a one-line Ghost Doctor
  comment (HJ-2.6), and the buttons Measure again and Done.
- HJ-2.6 Comments by bpm: < 55 "Slow as a crypt door.", 55-75 "Steady as a gravestone.", 76-90
  "A lively corpse.", 91-110 "Racing like a bat out of the belfry.", > 110 "Your heart is fleeing
  the castle. Rest, then try again."
- HJ-2.7 The last saved reading is shown on the screen.

## HJ-3 Measurement
- HJ-3.1 CameraX ImageAnalysis on the back camera, torch on, about 30 fps, the smallest resolution
  that works, keep-only-latest. Auto exposure and white balance locked after 1 s where supported.
- HJ-3.2 Per frame: the mean red of a centre region (from YUV: Y and V planes give red), plus Y
  mean, and the spread across the region. Every frame keeps its own timestamp; no fixed frame rate
  is assumed.
- HJ-3.3 Capture 25 s. Discard the first 3 s. Resample to an even grid, detrend, bandpass
  0.7-3.5 Hz (42-210 bpm).
- HJ-3.4 Two estimates: peak intervals and the dominant FFT frequency. When both agree within 8 bpm,
  report the median of the valid peak intervals.
- HJ-3.5 Confidence: Good when both agree and the intervals are regular; Fair when they agree but
  intervals are less regular; Poor (no BPM) otherwise.
- HJ-3.6 Finger check per frame: present when red-dominant and bright with low spread across the
  region. Too dark = no finger; very bright and not red = light leaking; very bright red with a
  flat, saturated signal = pressing too hard; large frame-to-frame jumps = motion.
- HJ-3.7 Torch off on finish, cancel, error, leaving the screen, and after a hard cap of 40 s.
- HJ-3.8 Every threshold lives in one constants file.

## HJ-4 Errors (each says exactly what to do)
- HJ-4.1 No finger: "The jar is empty. Cover the camera and flash with your fingertip."
- HJ-4.2 Too much light: "Too much moonlight. Cover the lens completely."
- HJ-4.3 Pressing too hard: "Gently, Doctor. You're squeezing the life out of it. Lighten your touch."
- HJ-4.4 Movement: "The creature twitched. Hold still and we'll start again." The capture restarts.
- HJ-4.5 Poor signal at the end: "The spirits are unclear. Try a warmer finger." with Measure again.
- HJ-4.6 No flash: "This phone has no flash, so the lab can't light your fingertip. Try another
  phone." with Close.

## HJ-5 How the reading is used
- HJ-5.1 Readings are saved on the phone (DataStore): time, bpm, confidence, source "camera".
- HJ-5.2 Optional "Save to Health Connect": asks for heart rate write permission and writes a
  HeartRateRecord (this app is the source). Hidden when Health Connect is not available.
- HJ-5.3 A spot reading does not change the equivalent age by default. It is used as a resting
  heart rate fallback only when there is no watch resting heart rate in the last 7 days, and only
  after the user confirms "I sat still for 5 minutes". Only Good or Fair readings from the last 7
  days count. It is labelled "estimated from camera" where it appears (the ritual screen and the
  Stitched Monster's heart card and TalkBack label).
- HJ-5.4 When used as the fallback, the Stitched Monster's heart beats at this rate.

## HJ-6 Safety and privacy
- HJ-6.1 "Not a medical device. For wellness only." on the result.
- HJ-6.2 Frames are processed in memory only; never saved or sent. No network code.
- HJ-6.3 A warning when the phone is warm (thermal status moderate or worse); the torch never stays
  on beyond the cap.

## HJ-7 Accessibility
- HJ-7.1 TalkBack announces state changes and the result ("Measuring, 10 seconds left", "72 beats
  per minute, good confidence").
- HJ-7.2 The haptic tick can be turned off (saved).
- HJ-7.3 Reduced motion: a static jar and a simple progress bar.

## HJ-8 Tests
- HJ-8.1 Signal processing in a pure Kotlin class with no Android dependencies.
- HJ-8.2 Property tests: a synthetic pulse at any rate 45-180 bpm, with random noise, frame jitter
  and frame rates 15-60 fps, returns a BPM within +-3 of the truth. Flat or random signals return
  Poor and no BPM.
- HJ-8.3 Unit tests for finger detection, the error states and torch shutdown.
- HJ-8.4 Compose previews: the Home icon, the idle jar, measuring, the result and each error.
