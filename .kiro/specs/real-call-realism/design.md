# Real Call Realism: design

## Colab pipeline today (for reference)

Setup per future: SAM ages the photo -> LivePortrait animates it with the user's script footage for 10 s
(`{tl}_base.mp4`, `flag_pasteback=True`) -> `Compositor.composite` packs colour + alpha (`{tl}_idle.mp4`). Speech:
Chatterbox TTS + `voice.shift` (ffmpeg pitch/tempo per profile) -> MuseTalk lip-syncs `{tl}_base.mp4` from a cursor ->
composite with the WAV. `server.Models` is a protocol; tests use a fake. Ages: `s.ages = {chronological, as_is, fixed}`.

## RR-1 `lab-server/aged_voice.py` (new, CPU, unit-testable)

- `strength(looks, real) -> float`, `settings(looks, real, median_hz) -> AgeVoiceSettings` (dataclass, `asdict` goes in
  `call_meta.json`): semitones, formant_ratio, tempo, pause_stretch, tremor_hz (seeded 4-6), tremor_depth, breath_db
  -32, shelf_db -2, shelf_hz 8000, lufs -16.
- `age_voice(src: Path, out: Path, looks, real, seed) -> AgeVoiceSettings`. Order: read -> pauses (numpy, silences of
  80 ms or more found from a 10 ms RMS envelope) -> pitch lowering + tremor (Praat Manipulation: pitch tier points x
  2^(-st/12) x (1 + depth sin(2 pi f t) x vowel weight), overlap-add resynthesis) -> formants (Praat "Change gender",
  new pitch median 0 = keep) -> tempo (Praat "Lengthen (overlap-add)", factor 1/tempo) -> breath (white noise, Butterworth
  band-pass 1-6 kHz, scaled to -32 dB under the voice RMS, times a smoothed voiced gate) -> high shelf (biquad) -> LUFS
  (pyloudnorm) -> WAV 24 kHz mono.
- `expected_duration(src_seconds, settings, pause_seconds)` for the 5% test.
- Wiring: `RealModels.age_voice(wav, looks, real, seed)`; `server.render_sentence` calls it right after `tts` when
  `AGE_VOICE` is on and the model has it (fake models do not, so the API tests keep passing), and asks TTS for the
  "healthy" (no-shift) profile in that case. Settings are merged into `s.path("call_meta.json")` under
  `age_voice.{tl}`. requirements: `praat-parselmouth`, `pyloudnorm` (lock file too).

## RR-2 `lab-server/life.py` (new, pure numpy) + LivePortrait adapter in `motion.py`

- `periodic_noise(n, cells, rng)` smooth gradient noise that wraps (value at frame n equals frame 0) for loops;
  `noise(n, rng)` for speech.
- `energy_peaks(samples, sr) -> [seconds]` stressed syllables: 20 ms RMS envelope, local maxima above the 70th
  percentile, at least 0.25 s apart.
- `blinks(duration, rng, avoid, loop)` -> [(start, length, double)]; gaps 2.5-6 s, 120-180 ms, 15% doubles; none within
  150 ms of an `avoid` time; in a loop none crossing the end.
- `nods(peaks, min_gap=2.0)`.
- `track(seconds, fps, seed, strength, peaks=(), question=False, loop=False) -> Track` with per-frame arrays: yaw,
  pitch, roll (degrees), eye (1 open .. 0 closed), brow (0..1), breath (fraction of height, 0.003-0.005 peak). Head noise
  is scaled so noise + nod stays within +-2 (roll +-1). Breathing period 4 s young to 5 s old; in an 8 s loop it is
  rounded to a whole number of cycles (so both futures breathe every 4 s in the loop). `loop=True`: frame 0 and the
  frame after the last match, so the clip loops.
- LivePortrait (pinned 9b294b3d): a `.pkl` driving template is loaded when `driving` ends in `.pkl`. With
  `flag_relative_motion` only differences from frame 0 matter: `R_new = (R_d_i @ R_d_0^T) @ R_s`,
  `exp_new = exp_s + (exp_d_i - exp_d_0)`, `t`, `scale` likewise. The template is
  `{n_frames, output_fps, motion: [{scale, R, exp, t, kp, x_s}], c_eyes_lst, c_lip_lst}`. So the adapter builds it from the
  track: R from LivePortrait's own `get_rotation_matrix(pitch, yaw, roll)`; exp zeros (1, 21, 3) plus a brow offset on
  keypoints 1 and 2 (y); t zeros, scale ones, kp / x_s zeros; `c_eyes_lst` = open ratio x eye (the open ratio read from
  the source with LivePortrait's own `calc_ratio`, 0.35 if that fails), `c_lip_lst` zeros; run with
  `flag_eye_retargeting=True`, `flag_stitching=True`, `flag_pasteback=True`. Brow scale and the open ratio are tuned on
  the first GPU run.
- Breathing is 2D, in the compositor: each frame and its matte are stretched vertically about the frame's bottom edge
  by (1 + breath) before packing (`Compositor.composite(..., breath=None)`).
- Server: setup renders `{tl}_idle.mp4` from an 8 s loop track (`IDLE_LOOP_S = 8`), and keeps `{tl}_base.mp4` from the
  footage driver for the fallback path. `render_sentence`: aged WAV -> peaks -> track (seed from the clip key) ->
  `animate_track(face, track, out)` -> MuseTalk on that clip from 0 -> composite with breath. Any failure there falls
  back to the old base + cursor path. `call_meta.json` gets `idle_life` (seed, ranges).
- Notebook: settings `AGE_VOICE = True`, `IDLE_LIFE = True`; install line; an A/B cell; an idle-loop check cell
  (first vs last frame mean absolute difference under 6 of 255).

## RR-3 App (real call only)

- `futureself/RealCallLook.kt` (pure, unit-tested):
  - `Lab` conversion (sRGB <-> CIE Lab, D65), `LabStats(mean[3], sd[3])`, `stats(pixels, weights)`.
  - `ColorTransfer.coefficients(src, dst, strength = 0.5)` -> gain[3], offset[3] in Lab:
    `g = 1 + k (sd_d / sd_s - 1)`, `b = k (mu_d - mu_s sd_d / sd_s)`; `apply(lab)`.
  - `LightWrap.weight(alpha)`: 0 outside 0.05..0.6, a smooth bump inside, times 0.35.
  - `Handheld.offset(t, seed)` -> (x, y) px, smooth noise, `|x|, |y| <= 3`.
  - `EdgeCleanup` constants: erode 1 px, feather 1.5 px.
- `PackedVideoRenderer`: uniforms for the Lab gain and offset (identity until the stats are ready), erode + feather on
  the matte (min of 4 neighbours, then smoothstep over 1.5 px), light wrap from a blurred-backdrop texture sampled at the
  fragment's screen position. All uniforms are float fields set from the main thread; nothing is allocated per frame.
- Stats: the person from the first frames already read for the alpha box (`LabController.matteBox`); the backdrop from
  the painted image through the same scene transform, in a region 20% larger than the person's box, once per call on a
  background thread. The blurred backdrop is drawn once into a small bitmap (1/4 size), box-blurred to 2% of the width
  and uploaded as a texture.
- `CameraUnity` composable over the backdrop and person, under the overlay: grain from one precomputed noise bitmap,
  offset per frame (no allocation), alpha about 0.05; a faint radial vignette; softness as a 0.5 px blur on the scene
  layer (API 31+, none below). Handheld drift is one `graphicsLayer` translation on the box that holds both the backdrop
  and the person, so they always move together.
- Reduced motion (`still`) or battery saver (`PowerManager.isPowerSaveMode`): grain static, drift 0; battery saver
  limits the grain update to 30 fps.
- Previews: before/after colour match (CPU-applied on a sample), light wrap on, reduced motion.

## Demo call re-render

Clips are rendered by the lab; the demo call is a saved copy of the phone's clip cache. Steps: run the updated notebook,
set up the future self again in the app, make a call, ask the suggested questions, then use the debug "Save as demo
call" action. Part 3 applies at playback, so the demo gets it with no re-render.
