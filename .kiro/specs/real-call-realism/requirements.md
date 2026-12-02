# Real Call Realism: aged voice, idle life, light match

Scope: the Colab lab (notebook and `lab-server/`) and the real (lab) call screen only. Not the on-device fallback,
Home, Trends, Breakdown or the watch app. About and README only get the disclosure line (user exception). No new
network code in the app. No keys or model weights in the repo.

## RR-1 Aged voice (Colab)

- RR-1.1 Runs after Chatterbox and before MuseTalk, so the lips sync to the aged audio. Per future (A and B have
  different looks ages).
- RR-1.2 Strength s = clamp((looksAge - realAge) / 50, 0, 1). looksAge is the future's age sent at setup
  (`as_is` / `fixed`), realAge is `chronological`.
- RR-1.3 With praat-parselmouth, numpy and scipy:
  - Pitch: median lowered by 1 to 2.5 semitones x s (2.5 for a median at or above 200 Hz, 1 at or below 100 Hz,
    linear between).
  - Formants: ratio 1.0 down to 0.95 x s via Praat "Change gender", keeping the pitch from the step before.
  - Tempo: 1.0 down to 0.90 x s, pitch kept (overlap-add), and pauses (silences of 80 ms or more, which is where commas
    and full stops fall in TTS audio) lengthened by up to 40% x s, at most +250 ms each.
  - Tremor: 4 to 6 Hz pitch wobble, depth 0.5 to 1.5% x s, only on vowels (the loudest voiced frames).
  - Breath: band-passed noise 1 to 6 kHz at about -32 dB under the voice, gated to voiced parts; high-shelf -2 dB
    above 8 kHz.
- RR-1.4 Loudness normalised to -16 LUFS, saved as WAV; the pipeline continues as before.
- RR-1.5 Flag `AGE_VOICE` (notebook setting, env var, default on). When on, the old ffmpeg per-profile pitch/tempo
  shift is skipped (no double ageing). When off, the old shift stays.
- RR-1.6 The settings used per future are written to the session's `call_meta.json`.
- RR-1.7 A notebook cell plays original vs aged for both futures (A/B listening).

## RR-2 Idle life (Colab)

- RR-2.1 Procedural motion from LivePortrait, driven by a generated motion template (no freezing between lines or
  while listening):
  - Blinks: every 2.5 to 6 s, 120 to 180 ms, sometimes a double blink; never on a stressed syllable while speaking.
  - Head: smooth noise; yaw and pitch within +-2 degrees, roll within +-1 degree. A small nod on stressed words
    (audio energy peaks), at most one per 2 s.
  - Breathing: shoulders and chest rise 0.3 to 0.5% of the height every 4 to 5 s, slower when older.
  - Eyebrows: a slight raise at the start of a question (line ending in "?").
- RR-2.2 An 8 s idle clip per future, no speech, starting and ending on the same pose, so it loops without a jump. It
  replaces the old 10 s idle loop under the same file name, so the app plays it between answers and while listening
  with no app change.
- RR-2.3 Each spoken line gets its own motion (blinks avoid its stressed syllables, nods on its peaks, eyebrows on a
  question) before MuseTalk lip-syncs it.
- RR-2.4 LivePortrait pastes the face back onto the full upper-body frame before alpha packing (Real Call Fixes
  framing kept).
- RR-2.5 Seeded random (session, future, text), so a re-render is the same.
- RR-2.6 If the generated-motion path fails, the lab falls back to the old footage-driven motion and logs it; setup
  never fails because of idle life.

## RR-3 Light and colour match (app, real call only)

- RR-3.1 Colour match once per call: backdrop mean and standard deviation per channel in Lab, in a region around the
  person; the same on the person (alpha > 0.5, first frames). Reinhard transfer to the person at 50% strength.
  Precomputed per-channel gain and offset; applied in the person's GL shader (runs on every API level, so it is the
  "AGSL on 33+" and the "fallback below" in one path).
- RR-3.2 Light wrap: the backdrop blurred (radius about 2% of the width), blended into the person's edges where alpha is
  0.05 to 0.6, strength 0.35.
- RR-3.3 Edge cleanup: alpha eroded by 1 px and feathered by 1.5 px.
- RR-3.4 Whole-frame unity over backdrop and person, under captions and controls: fine animated film grain at low
  opacity, very slight softness, a faint vignette.
- RR-3.5 Handheld feel: backdrop and person move together, at most 3 px, slow noise. Never separately.
- RR-3.6 Reduced motion or battery saver: no grain animation and no drift (static grain stays).
- RR-3.7 No per-frame allocations; coefficients precomputed; 60 fps (30 on battery saver).

## RR-4 Disclosure

- About and README: "Future Self voice is your own voice, cloned and aged with AI."

## RR-5 Tests and previews

- Colab: output audio exists and its duration matches the expected stretch within 5%; the idle clip's first and last
  frames differ by under a small threshold (unit test on the motion track, notebook check on the rendered clip).
- App unit tests: colour transfer coefficients from sample stats; light wrap only affects the edge alpha range; drift
  bounded to 3 px.
- Compose previews: before/after colour match, light wrap on, reduced motion.
- Re-render of the demo call: needs a Colab GPU and the phone (steps in design.md).
