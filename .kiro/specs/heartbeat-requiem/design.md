# Heartbeat Requiem: design

## Files
Shared core (`shared/src/com/watchage/core/night/`, pure Kotlin, compiled into the phone and watch):
- `NightConstants.kt`: every threshold (HR-1.2).
- `NightSpikeDetector.kt`: `HrPoint`, `StageSpan`, `NightRecord`, `Spike`, `NightAnalysis`,
  `NightResult` (NoSleep, TooFewSamples, Ok), `analyse`, `scanNights`.

Phone, package `com.watchage.requiem` (pure, no Android):
- `RequiemConstants.kt`: sample rate, 90 s, key, levels, timings.
- `RequiemSynth.kt`: `render(analysis)` to a float buffer, and `stabTimes`.
- `RequiemWav.kt`: 16-bit PCM and WAV bytes.
- `RequiemText.kt`: one-liner, TalkBack description, clock text.
- `RequiemShape.kt`: the curve and bands as 0..1 numbers for drawing.
- `DemoNight.kt`: calm and spiky made-up nights (demo mode, previews).

Phone, Android side:
- `NightReader.kt`: Health Connect reads (last night, last 14 nights).
- `RequiemPlayer.kt`: `AudioTrack` (static buffer), audio focus, headphone unplug.
- `RequiemExport.kt`: WAV into `filesDir/requiem/`, share through `FileProvider`.
- `ui/trends/requiem/RequiemViewModel.kt` and `RequiemCard.kt`: the card, its states and previews.
- `res/xml/requiem_paths.xml` and a provider entry in the manifest.

## Spike rule
Samples are sorted by time. A run is consecutive samples at or above
`baseline + max(15, 0.25 * baseline)`; a gap over 3 minutes ends a run. A run is a spike when
last time minus first time is at least 2 minutes. Peak is the highest bpm in the run. Severity =
`0.25 + 0.75 * (peak - threshold) / 40`, kept between 0 and 1.

## Synth path
```
control frames (100 per output second): hr, deep, rem, awake  <- night mapped to 90 s, smoothed
per sample: drone (sine + soft saw + fifth + minor third) -> two low-pass poles (cutoff from hr)
          + heartbeat thump (rate = hr clamped 40-120)
          + bells (REM) + wind (awake)
          x master fade (last 6 s)
add: stabs (reverse swell, then cluster) per spike
add: one final heartbeat (after the fade)
soft limit: tanh
```
- Root D2 (73.42 Hz); chord moves every 22.5 s through D, Bb, G, C (semitones 0, -4, -7, -2 below
  the root, kept in D minor). Deep sleep glides the drone down an octave.
- Stab: saws at D4, Eb4, A4, Bb4 (two minor seconds), low-pass 5000 Hz falling to 1200 Hz, 5 ms
  attack, decay 1 to 2 s by severity. Swell: 1.2 s of rising noise and cluster before the onset.
- Randomness (bells, wind): a small xorshift seeded by the night's end date, so output is repeatable.
- Spikes are rendered in their own pass, so a test can add or remove a spike and compare buffers.

## Playback
`AudioTrack` in static mode holds the 16-bit buffer (about 8 MB). The card polls the playhead once
per frame while playing and draws it from state read in the draw phase, so Trends does not
recompose. Audio focus is requested on play; loss pauses. `ACTION_AUDIO_BECOMING_NOISY` pauses.
Rendering happens on the first Play, Save or Share (about a second), not when Trends opens.

## Card states
Loading, NeedsAccess, Unavailable, Empty, Ready. `RequiemContent` is stateless so previews cover
calm, spiky, no data and playing.
