# Future Self Call: design

## Files
Pure Kotlin, unit-tested (`futureself/`):
- `FaceMesh.kt`: obj parser (UV per vertex from the `vertex/uv` face entries, triangles) and
  `FaceRegions` (lid pairs, jowls, under-eyes, mouth corners, jaw, inner lips, oval, not-skin).
- `AgingMath.kt`: `AgingConstants`, `Timeline`, `TimelineLook`, intensity and ages; `FutureAges` gets
  the looks from the engine through `ToolRegistry` (best_next_step, then what_if).
- `LipSync.kt`: 20 ms RMS envelope (30 ms attack, 90 ms release) and lip width; `FacePose`;
  `MeshWarp` (sag or lift, thin lips, blink, jaw); `BlinkClock`.
- `FaceGuidance.kt`: capture checks (faces, yaw, pitch, eyes open, light) and `OfflineLines`.
- `LiveSession.kt`: Live constants and prompts, and the dispatcher: setup, greeting, audio,
  captions, interruptions, tool calls and responses, cancellations, resumption handles, goodbye at
  4:30, end at 5:00, one resume.

Android:
- `FaceTools.kt`: MediaPipe Face Landmarker (live and image modes), hair Image Segmenter,
  `FutureSelfStore` (photo in `noBackupFilesDir/future_self/`, consent flag, delete).
- `gl/AgingRenderer.kt`: OpenGL ES 3 renderer and shaders; `AgingTextures`.
- `audio/CallAudio.kt`: `MicStream` (16 kHz, AEC, NS), `PcmPlayer` (24 kHz, feeds lip sync in 20 ms
  slices), `OfflineVoice` (TextToSpeech to WAV, played through `PcmPlayer`).
- `LiveSocketOkHttp.kt`: OkHttp WebSocket to the constrained endpoint with `access_token`.
- `network/GhostDoctorClient.liveToken()`; `ui/futureself/` ViewModel and screens; the entry button
  `FutureCallButton` on the Ghost Doctor screen; route `future_self`.
- Worker: `handleLiveToken` (`action: "live_token"`).

## Renderer
```
pass 1  photo quad (cover, centred on the face, sway/breath/nod)  + grey hair in the mask
pass 2  468-vertex mesh at warped positions, photo sampled at the original positions
        youth: 5x5 edge-preserving smoothing on skin, brighter under-eyes, +12% saturation
        aged:  x sag (rgb by alpha*I) -> x spots -> x sharpened wrinkles -> skin grade
        alpha 0 on the oval, so the face blends into the photo
pass 3  mouth-interior triangles (all corners on the inner lips) in dark red, alpha by jaw opening
```
Canonical UVs sample textures at (u, 1 - v); textures are uploaded straight (not premultiplied) so
alpha stays the layer strength. The mesh covers the eyes and the mouth (no holes), so blinks close the
lids onto the lower lid and darken the eye slightly. Timeline switches morph intensity and youth over
1.5 s with smoothstep (instant when still): one face, so no double image.

## Ages
| Timeline | Age shown | Intensity | Youth |
|---|---|---|---|
| As is | 70 + (equivalent - chronological) | smoothstep((age - 45) / 40), 0.15..1 | 0 |
| Fixed | same, after what_if with the top best_next_step | never above as is | 0 |
| Younger | max(25, chronological - years saved by good habits) | 0 | 0.7 |

## Live call
- Token: Worker POSTs `v1beta/auth_tokens` with `uses: 1`, `expireTime` +8 min, `newSessionExpireTime`
  +1 min, `bidiGenerateContentSetup` {model `models/gemini-3.8-live`, generationConfig: AUDIO, voice
  Gacrux} and `fieldMask: "model,generationConfig"`, so the phone cannot change model or voice.
- Phone setup: same model and config, system instruction for the timeline, the seven tool
  declarations, input and output transcription, `START_OF_ACTIVITY_INTERRUPTS`, session resumption,
  sliding-window compression. After `setupComplete` a one-off text turn asks for the opening line.
- Model audio -> `PcmPlayer` (and lip sync). `interrupted` -> flush. `toolCall` -> ToolRegistry on a
  background coroutine -> `toolResponse` with matching ids (skipped if cancelled).
- Drop: reconnect once with the last resumption handle (no second greeting); otherwise end.

## Offline
No validated network or no Worker: the faces still render; chips speak `OfflineLines` (engine numbers
only) through TextToSpeech at pitch 0.85, rate 0.9, with the same lip sync.
