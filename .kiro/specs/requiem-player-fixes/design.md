# Design

## Audio as one raw cache
Every piece (live Lyria or offline organ) is written as raw 48 kHz stereo 16-bit PCM with the pulse already mixed
in: `filesDir/requiem/hb2_<night>_<genre>_<haunt>.pcm` (about 17 MB for 90 s), plus the same audio as AAC
(`.m4a`) for the video. A `.pcm.part` file grows while it is generated and is renamed when complete.

- Playback is always the PCM file through a streaming AudioTrack on its own thread (`PcmPlayer`). Seeking is a file
  offset; the buffered length is the file size; pausing pauses the track. Because the pulse is in the audio and the
  scene reads the player position, audio, pulse, needle, sky and ghosts can never drift apart.
- `RequiemHub` (process-wide object) owns at most one `Generation` (one Lyria session) and the one `PcmPlayer`.
  `generate(key, ...)` returns the running generation for that key, or starts one; a different key while one runs is
  refused. Play during an export attaches the player to the growing `.part` file.
- `Generation`: Lyria via the Worker (the existing LyriaClient), no speaker. Each chunk: pulse mix, append to the
  part file, encode to AAC. No audio in 10 s or a failure: render the offline organ, mix the pulse, resample to
  48 kHz stereo, write both files, and mark `offline = true`.

## Progress
`ExportProgress` (shared, pure): stages COMPOSE 0-60, MIX 60-70, RENDER 70-100; `report(stage, fraction)` keeps
the maximum so the value never goes backwards; a cached piece starts at 60.

## Export job
`RequiemExportWorker` runs as a foreground worker (dataSync type) with one notification showing the stage and the
percentage. It reads the night from a JSON file, asks the hub for the piece (cached or generated), then renders the
video with `VideoExporter`, posting progress through `setProgress`.

## Scene
- `SceneInput` gains `pulse` (0..1) and `spinDeg`. The needle's heard line widens and glows with the pulse.
- `DiscGeometry` holds the disc as drawn (centre 0.44, 0.775 of the scene; radius 0.16 of the width; tilt 0.22;
  in-plane angle 0). The marker and the groove shine are drawn in flat disc space and mapped by one
  `android.graphics.Matrix` (rotate spin, scale Y by tilt, rotate in-plane angle, translate to the spindle) on the
  native canvas, clipped to the disc oval. The disc art is never rotated.
- `SpinState` integrates the angle per frame with a speed that eases to 120 degrees/s or 0 over 300 ms.

## Player UI
Fixed 168 dp player: buffered + played seek track (Canvas, tap and drag, enlarged thumb and a time bubble while
dragging, clamped to the buffered part), times in tabular figures, -10 s, play/pause (64 dp), +10 s. Semantics:
progress range info and a setProgress action; custom actions for 5 s steps. A fixed 64 dp progress area shows the
export stage label, a bar and one percentage, or a blank space of the same height.

## MediaSession
`RequiemMedia` (framework `MediaSession` + `Notification.MediaStyle`): play, pause, seek-to; artwork is a phonograph
frame drawn once with the scene code into a bitmap. Released when the player stops.
