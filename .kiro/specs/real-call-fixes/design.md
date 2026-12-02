# Real Future Self Call Fixes: design

## Sound (RC-1)

- `lab-server/composite.py`: `has_audio()` (ffprobe) and `ensure_audio()` run after each spoken composite.
- `LabPlayer`: `ExoPlayer.Builder(...).setAudioAttributes(USAGE_MEDIA + AUDIO_CONTENT_TYPE_SPEECH, handleAudioFocus = false)`.
  Focus is not handled per player: two players in one call would take focus from each other and the hidden one would
  pause the audible one. `LabController` holds one `AudioFocusRequest` (media, gain) for the whole call instead.
- `FutureSelfViewModel.openLab()` no longer calls `route(true)`. The lab call stays in `MODE_NORMAL`, so Android routes
  media to the speaker or to connected headphones by itself. The lab speaker button keeps its state but no longer
  moves the sound to the earpiece (the spec forbids the voice-call stream).
- `LabController.switchTimeline`: after the crossfade, every player except the new one is set to 0 and the new one to 1
  (`LabVolumes.of`). The candlelight voice (phone TTS) plays as media too.
- `LabCallContent` polls `STREAM_MUSIC` once a second during the call and shows a "Turn up volume" pill when it is 0.

## Whole person (RC-2)

- `PackedVideoRenderer` draws the picture into a rect given in view pixels (`setRect`) instead of covering the view.
- `CallFraming.labPerson(vw, vh, controlsTop, box)` returns the picture rect: scale = min(width share, height share,
  1.0), side and top margins 6%, the person centred; bottom on `controlsTop`, or on the screen bottom when the box
  touches the picture's bottom (a waist cut).
- `LabController.matteBox` takes the union of the boxes at 0.2, 0.6 and 1.0 s of the idle loop.
- The controls' reserved height is a fixed 168 dp above the navigation bar (bar, switch pill and padding), so the layout
  never waits for a measurement.

## Pumpkin (RC-3)

- `CallFraming.labScene(vw, vh, seat, person, insetPx, minSizePx)` returns the one backdrop transform, the pumpkin box and
  whether it is seated. It tries the default crop, then sideways crop shifts nearest first, then the corner.
- `PaintedBackdrop` takes the scene and draws the backdrop and the pumpkin in one canvas; the person is drawn after it.
- The corner pumpkin is at least 64 dp; the carved digits are about a quarter of the art's height, so 16 dp or more.

## Labels (RC-4)

- `SwitchLabels.of(equivalentAge, realAge)` in `futureself`: short labels and TalkBack text for each timeline.
- `SwitchPill` and `CallOverlay` take optional labels; the lab call passes them, the fallback keeps its own.

## Manual checklist (phone)

1. Speaker: start a lab call with no headphones. The answer plays from the loudspeaker at media volume.
2. Volume keys during the call change the media volume and the sound follows.
3. Headphones: plug in (or connect Bluetooth) before and during the call. The sound moves to the headphones.
4. Volume 0: turn media volume to 0. "Turn up volume" shows; turn it up and the hint goes.
5. Switch futures mid-answer twice quickly: only one voice is heard afterwards.
6. Captions on: words appear with the voice.
7. The whole upper body shows, nothing cut at the sides or top; the pumpkin is visible (seated or top right).
8. Labels read Stay/Change (or Keep/Slip for a fit user); TalkBack reads the long text.
