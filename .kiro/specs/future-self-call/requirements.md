# Future Self Call: requirements

v1, 30 Nov 2026. A live voice "video call" with your future (or younger) self. One selfie is aged on
the phone from your real habit data, animated as a talking portrait, and connected to the Gemini Live
API. You ask "What did I do wrong?" and your older self answers out loud with real numbers from the
engine. Then you switch to the timeline where you fixed your worst habit, and see and hear the change.

Changes only: the Ghost Doctor screen (one entry button), this feature, and the Worker (a token
endpoint). Reuses the ghost-doctor-tools `ToolRegistry`; engine maths unchanged. Unchanged: Home,
Breakdown, Trends, About, the portrait, the monster, the watch app. No keys in the repo. Reveal and
call screens show "Not a prediction. A wellness reflection." Contract: `.kiro/steering/future-self-call.md`.

## FS-1 Entry and consent
- FS-1.1 "Call your future self" button on the Ghost Doctor screen: small rotary phone icon, LabNotes label.
- FS-1.2 First use: consent sheet in plain words. The photo never leaves the phone. During a call your
  voice and text summaries of your habits go to Google's Gemini Live; on the free tier Google may use
  them to improve its products. No raw health data is sent. Buttons: Agree, Not now.

## FS-2 Selfie capture
- FS-2.1 CameraX front camera; MediaPipe Face Landmarker in live mode for guidance; then one still.
- FS-2.2 Checks: one face, roughly frontal (yaw and pitch under 15 degrees), eyes open, enough light.
  Retakes: "Too dark. Even ghosts need a lamp.", "Two faces? Only one of you gets to grow old here.",
  "Look at me, not the ceiling."
- FS-2.3 The still is saved in app-private storage only. "Delete my photo" is in the call screen menu.

## FS-3 Aging renderer (on device, OpenGL ES 3 in an AndroidView)
- FS-3.1 Face Landmarker in image mode on the still. The first 468 landmarks are the mesh vertices;
  the photo is the base texture; the canonical UVs (from `canonical_face_model.obj` faces, vertex/uv)
  sample the aging textures; the obj triangles are the mesh.
- FS-3.2 Layers scaled by intensity 0..1: multiply sag shading, then age spots, then wrinkles (slightly
  sharpened). Skin grade inside the face minus eyes, brows and lips: less saturation, warmer, less contrast.
- FS-3.3 Grey hair: Image Segmenter (hair model) on the still; inside the mask, desaturate and lighten
  toward silver by intensity.
- FS-3.4 Sag warp: jowl, under-eye, upper eyelid and mouth-corner vertices move down by up to 1.5% of
  face height at full intensity. Lips thin slightly.
- FS-3.5 Younger timeline: no textures; edge-preserving skin smoothing, brighter under-eyes, a little
  more saturation, a very slight upward lift of the same vertices.
- FS-3.6 Ages (via ToolRegistry): projected age at 70 = 70 + (equivalent - chronological). Intensity =
  smoothstep((projected - 45) / 40), clamped 0.15..1. Fixed timeline: best_next_step's top step applied
  through what_if first, so it never looks older. Younger self: current age minus the years the good
  habits save, or 25, whichever is older.
- FS-3.7 Side-by-side reveal once before the call: "This is you at 70, if nothing changes."

## FS-4 Talking portrait
- FS-4.1 Output audio drives the mesh: RMS over 20 ms windows opens the jaw (lower lip and chin down);
  a simple spectral split widens or rounds the lips. Attack about 30 ms, release about 90 ms.
- FS-4.2 Idle: blink every 3-6 s, tiny head sway and breathing scale, faint candle flicker. Listening:
  a slight nod while the user speaks.
- FS-4.3 Reduced motion or battery saver: mouth movement only.

## FS-5 Gemini Live call
- FS-5.1 Worker endpoint mints a short-lived ephemeral token: single session, minutes of expiry, locked
  to the Live model and config. Key stays a Worker secret. Nothing logged.
- FS-5.2 Phone connects to the Live WebSocket (constrained endpoint) with the token. Model
  `gemini-3.8-live` (current id in Google's ephemeral token docs, 30 Nov 2026). Audio responses, input
  and output transcription, one prebuilt older, warmer voice, barge-in on.
- FS-5.3 Mic: AudioRecord 16 kHz mono PCM16 with echo cancellation and noise suppression. Model audio
  (24 kHz PCM16) plays through AudioTrack and feeds the lip-sync analyser.
- FS-5.4 The seven ghost-doctor-tools functions are Live function declarations, run locally, answered
  with tool responses.
- FS-5.5 System instruction: you are the user at age N on this timeline, first person to your younger
  self; warm, a little haunting, honest; two or three sentences; every number from a tool result;
  answer first, then one thing to start this week; wellness only; lighter and grateful when fixed.
- FS-5.6 5 minutes per call, a gentle goodbye at 4:30. Resume once if the socket drops; after that
  end gracefully.

## FS-6 Call screen
- FS-6.1 Full-screen face, small live self-view, timer, captions (toggle), Mute, Switch timeline
  (as-is, fixed, younger), End call.
- FS-6.2 Chips: "What did I do wrong?", "What should I start tomorrow?", "Was it worth it?",
  "What do you wish I'd stopped?" A chip is sent as a user text turn.
- FS-6.3 Switching timeline cross-fades the face over 1.5 s (instant under reduced motion) and tells the
  model the new age and timeline.
- FS-6.4 Opening line, for example: "So... you finally called. Sit down, we need to talk about your sleep."
- FS-6.5 Errors: "The line to the future is dead. Check your connection." / "I can't hear you from
  2060. Allow the microphone." / "The operator hung up. Try again in a moment."

## FS-7 Offline fallback
- FS-7.1 Without a network the aged faces still show; a chip plays one scripted line built from the
  engine through Android TextToSpeech (pitch about 0.85, rate about 0.9), with the same lip sync.

## FS-8 Tests
- FS-8.1 Unit: obj UV parsing (468 vertices, each with a UV), intensity mapping, timeline ages,
  envelope smoothing, the Live dispatcher with a fake socket (tool call, tool response, interruption,
  drop then resume, 5-minute cap).
- FS-8.2 Properties: intensity within 0.15..1; fixed never above as-is; envelope within 0..1.
- FS-8.3 Previews: consent, capture guidance, reveal, call screen per timeline, offline.
- FS-8.4 Manual: front camera in dim light, glasses, beard, a 30 fps demo recording.
