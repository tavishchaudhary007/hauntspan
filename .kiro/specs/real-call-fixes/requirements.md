# Real Future Self Call Fixes: requirements

Scope: the lab (real) call screen, its players, and the Colab export step only. The fallback call, Home, Trends,
Breakdown, About and the watch app are not touched.

## Diagnosis (done before any change)

Sound path of a lab clip: Colab TTS WAV -> MuseTalk lip sync -> `composite.py` packs colour + matte and muxes the WAV
-> MP4 downloaded to the phone cache -> `LabPlayer` (Media3 ExoPlayer) per future.

Findings:

1. **App routing (most likely cause).** `FutureSelfViewModel.openLab()` calls `route(true)`, which switches the phone to
   `AudioManager.MODE_IN_COMMUNICATION` and sets a communication device. The lab clips play through ExoPlayer with its
   default media attributes. On Samsung phones, media in communication mode is routed and levelled as call audio
   (and the mic's echo canceller treats it as far-end audio), so the clip can be silent or near silent. The on-device
   call is unaffected because it plays through an `AudioTrack` with `USAGE_VOICE_COMMUNICATION`.
2. **Players.** Each future has its own ExoPlayer and both play at all times; only the volume says which one is heard
   (start: the opening future at 1, the other at 0). A switch cancelled mid-crossfade could leave both at partial
   volume. Neither player declares audio attributes or asks for audio focus.
3. **Colab export.** `Compositor.composite` muxes the WAV with ffmpeg's default stream selection and never checks the
   result. If the encode drops the audio, the app gets a silent clip and nobody notices.
4. The call's mute button only mutes the microphone; it never touches the players. Not a cause.

It cannot be proven on the bench which one bit the user (the phone and Colab were not reachable). The fixes cover all
three.

## RC-1 Sound

- RC-1.1 After every spoken clip is exported, ffprobe checks it has an audio stream. If not, the WAV is muxed back in
  (`-map 0:v:0 -map 1:a:0 -c:v copy -c:a aac -shortest`), and a second failure raises an error that names the clip.
- RC-1.2 Lab players use `USAGE_MEDIA` with `CONTENT_TYPE_SPEECH`. The lab call never switches the phone to
  communication mode and never uses the earpiece voice-call stream.
- RC-1.3 The call asks for media audio focus once when it starts and gives it up when it ends.
- RC-1.4 Exactly one player is audible (volume 1); every other player is at 0, also after an interrupted switch.
- RC-1.5 Headphones: normal media routing, so wired and Bluetooth headphones take the sound when connected.
- RC-1.6 When the media volume is 0 during the call, a "Turn up volume" hint shows. It hides when the volume is up.
- RC-1.7 Captions keep following the audible player's clock.

## RC-2 Whole person

- RC-2.1 The person is fitted, never cropped, and never drawn above 1.0x of the 720 x 1280 picture's pixels.
- RC-2.2 The alpha bounding box is cached from the first frames of the idle loop (union of several frames), with at least
  a 6% margin at the top and sides.
- RC-2.3 The controls' height is reserved when fitting.
- RC-2.4 When the source ends at the waist (the box touches the picture's bottom), that cut sits on the screen's bottom edge.
- RC-2.5 Colab keeps the whole upper body: the motion step pastes back onto the full frame and the composite fits the
  whole frame with its bottom on the picture's bottom.

## RC-3 Pumpkin visible

- RC-3.1 One backdrop transform, read from `future_call_backdrop.json` (seat_center_x 0.749, seat_top_y 0.772,
  seat_width 0.26 of the 768 x 1376 image). The pumpkin is placed with the same transform.
- RC-3.2 Layer order: backdrop, pumpkin, person, captions, controls.
- RC-3.3 If the person's box covers more than 30% of the seated pumpkin, the backdrop's crop shifts sideways. If no
  shift works, the pumpkin goes top right (18% of the width, 16 dp inset), moving left if it would cover the face.
- RC-3.4 The age number on the pumpkin is at least 14 sp.

## RC-4 Labels

- RC-4.1 "As is" / "Fixed" are replaced in the lab call. Equivalent age above real age: "Stay" / "Change". Equivalent at
  or below real age: "Keep" / "Slip".
- RC-4.2 TalkBack: "Future if you keep your habits", "Future if you change your habits", "Future if you let it slip".

## RC-5 Tests

- Unit: label choice; seat mapping at 9:16, 9:19.5 and 9:21; pumpkin fallback when covered; person fit never crops.
- Previews of the lab call at the three ratios.
- Manual checklist on the phone (in design.md): speaker, headphones, volume 0.

## Update 1 (user, after the first build)

- RC-1.8 Speaker off uses the voice-call stream: the phone goes to call mode with the earpiece, and the lab players switch
  to `USAGE_VOICE_COMMUNICATION`. Speaker on is plain media again (normal mode, speaker or headphones). The volume hint
  checks the stream in use.
- RC-4.3 The fallback call uses the same labels and TalkBack text (Stay / Change, or Keep / Slip for a fit user).
- RC-2.6 Replaces the 1.0x cap in RC-2.1: the person's alpha box fills about 80% (75 to 85%) of the call area's height
  (6% top margin, the controls' space below), never wider than the side margins, never cropped. Upscaling up to 2.0x,
  1.5x when the source is under 720 px tall. Bilinear filtering with a light sharpen when drawn above 1.0x.
  The app only sees the packed video (1280 px tall), so the 1.5x cap applies when that video is smaller.
