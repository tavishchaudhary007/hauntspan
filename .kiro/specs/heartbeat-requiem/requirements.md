# Heartbeat Requiem: requirements

v1, 30 Nov 2026. Turns last night's heart rate into an eerie piece of music, synthesised on the
phone. Calm nights are slow drones; spikes are sharp, dissonant stabs at the moments they happened.
It is the user's own soundtrack, and it gives the demo video copyright-free music.

Unchanged: Home, Breakdown, About, the portrait, the Stitched Monster drawing, the age maths and the
watch app. On Trends only a card is added, below the Stitched Monster. No network code in this
feature. Nothing is uploaded; the sleep and heart data stay on the phone.

## HR-1 Data
- HR-1.1 Read last night's `SleepSessionRecord` (and its stages if present) and every
  `HeartRateRecord` sample inside it from Health Connect (read permissions: sleep, heart rate).
- HR-1.2 `NightSpikeDetector` is pure Kotlin in the shared core folder (`shared/src`), so AR ghosts
  can reuse it. Baseline = median HR of the night. A spike = HR at or above
  baseline + max(15 bpm, 25 percent of baseline) for at least 2 minutes. It returns start, end, peak
  bpm and severity (0 to 1). Every threshold is in `NightConstants`.
- HR-1.3 `scanNights` looks at the last 14 nights and returns the nights that have spikes.
- HR-1.4 Three states: no sleep session, too few HR samples (under 30), or OK.
- HR-1.5 Demo mode plays a made-up night with two spikes (no Health Connect needed).

## HR-2 Composition (pure Kotlin, no Android)
- HR-2.1 The whole night is compressed into 90 seconds; each moment maps linearly.
- HR-2.2 Drone bed: two slightly detuned oscillators (sine and soft saw) through a low-pass filter,
  minor key, rooted near D2. Higher HR raises filter brightness and volume; calm stretches stay dark.
- HR-2.3 Heartbeat: a soft low thump whose speed follows the HR curve, kept to 40 to 120 a minute.
- HR-2.4 Sleep stages, when present: deep drops the drone an octave; REM adds a faint glassy bell
  shimmer; awake adds wind-like filtered noise.
- HR-2.5 Spikes: a dissonant stab (minor-second cluster, bright filter, sharp attack, 1 to 2 s
  decay) at the spike's mapped time, louder for higher severity, with a short reverse-swell lead-in.
- HR-2.6 The end is a slow fade and one final heartbeat.
- HR-2.7 Rendered offline to a float buffer, 44.1 kHz mono, then soft-limited so it never clips.
  The same night always renders the same audio (randomness is seeded from the night's date).

## HR-3 Screen (a card on Trends)
- HR-3.1 Card "Heartbeat Requiem" below the Stitched Monster. Title in LabNotes, subtitle
  "Last night, as music".
- HR-3.2 Player: the night's HR curve as a ghostly green line, sleep stages as faint bands, a
  playhead sweeping across, and a small ghost marker at each spike that flares as its stab plays.
- HR-3.3 Controls: Play or Pause, Restart, Save, Share. Shows the night's date, duration, baseline
  HR and number of spikes.
- HR-3.4 A one-liner: calm night "A lullaby for the dead. Peaceful."; 1 to 2 spikes
  "Something stirred at 3:12 am." (the strongest spike's time); 3 or more "The organ screamed all night."
- HR-3.5 Empty state: "No night to play yet. Wear your watch to bed and the organ will play
  tomorrow." If Health Connect read access is missing, a button asks for it.

## HR-4 Playback and export
- HR-4.1 `AudioTrack` with media usage. Respects audio focus (pauses when it is lost) and pauses
  when headphones are unplugged.
- HR-4.2 Save writes a WAV into app storage. Share sends it through a `FileProvider`. Nothing is
  uploaded.

## HR-5 Accessibility and motion
- HR-5.1 TalkBack describes the piece, for example "90 seconds, 2 spikes, at 2:40 am and 4:05 am".
- HR-5.2 With animations off or battery saver on: a static curve, no flaring, no sweeping animation
  of the markers. Playback still works.
- HR-5.3 Text keeps 4.5:1 contrast. Colour is never the only signal (stages and spikes are also in
  the description).

## HR-6 Tests
- HR-6.1 Property tests on `NightSpikeDetector`: a flat night has no spikes; an injected spike of any
  size above the threshold lasting 2+ minutes is found at the right time; no spike is shorter than
  the minimum.
- HR-6.2 Property tests on the synth: exactly 90 s of samples, never beyond plus or minus 1.0,
  deterministic for the same input, one stab per spike.
- HR-6.3 Compose previews: calm night, spiky night, no data, playing.
