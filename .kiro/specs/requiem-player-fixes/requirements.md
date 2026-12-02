# Requiem player fixes

Replaces parts of `requiem-screen-cls` (the today series, the middle heartbeat line, the export flow) and
`heartbeat-requiem-v2` (the Wind down tag). Only RequiemScreen, its view models, the music and export code and the
Trends doorway card change. Keys never enter the repo.

## RP-1 One data source: last night
1. The Requiem always plays last night (sleep start to wake). The "today" path is removed.
2. Lyria bpm = last night's resting HR (10th percentile) clamped 60..140, fixed for the piece. The night drives the
   local lub-dub pulse, density, brightness, sleep-stage layers and spike accents.
3. No night: "No night recorded yet", with a "Try the demo night" button (turns demo mode on).

## RP-2 One graph
1. Only the phonograph needle graph stays (HR line over the graveyard with time ticks). The middle heartbeat line
   and its code are deleted.
2. The needle line pulses on each lub-dub.

## RP-3 No "Wind down"
The tag, its field, strings, previews and tests are removed. Genre chips show the name only.

## RP-4 Export without playing first
1. Export MP4 works at any time.
2. With a cached night + genre + haunt piece, the video is built from it straight away.
3. Without one, the export job (WorkManager, foreground, notification) opens its own Lyria session, generates the
   whole piece silently into the cache (no speaker), with the local pulse mixed in, then renders the video. The user
   may leave the screen.
4. The sheet says "Composing your night (about 1.5 min), then building the video."
5. Lyria fails or does not connect in 10 s: the offline synth (with the pulse) is used and the notification says so.
6. One Lyria session at a time. Play during an export reads the same cache as it fills.

## RP-5 One progress number
1. One value 0..100 that never goes backwards. Stages: Composing music 0-60, Mixing heartbeat 60-70, Rendering
   video 70-100; with cached audio it starts at 60 (the mixing stage is the audio file's finishing step).
2. The stage label above the bar and one percentage; the same value in the notification.

## RP-6 Phonograph spin on the disc
1. The disc art never moves. Only a groove shine and a label marker turn.
2. `DiscGeometry`: spindle centre, radius, tilt (minor/major ratio) and in-plane angle of the drawn disc, as
   fractions of the scene size.
3. The spinning element is drawn in flat disc space (a circle about the spindle) and mapped by one matrix: rotate by
   the spin angle, scale Y by the tilt, rotate by the in-plane angle, translate to the spindle. Clipped to the disc
   ellipse.
4. Spin follows playback: stops on pause, eases in and out over 300 ms; none under reduced motion or battery saver.

## RP-7 Music-app controls
1. Seek bar with a draggable thumb, elapsed time left, remaining time right, one large play/pause, back 10 s and
   forward 10 s.
2. Tap or drag to seek; the thumb grows while dragging and a bubble shows the target time.
3. While generating, the generated part shows as a lighter buffered track and seeking stays within it; once cached
   the whole bar seeks.
4. Seeking moves audio, pulse, the needle, sky colour and spike ghosts together (the pulse is in the audio; the scene
   reads the same position). No ghost replays for skipped spikes. (Haptics were removed earlier.)
5. Pause keeps the position. Leaving the screen pauses; coming back resumes from the same spot (the player lives in
   a process-wide holder, not a new session).
6. MediaSession with a media notification and lock-screen controls (play, pause, seek), artwork = a phonograph
   frame.
7. TalkBack labels, the seek bar adjustable in 5 s steps, 48 dp targets. Fixed heights for the player, the graph and
   the progress area.

## RP-8 Performance
The seek bar and the spinner read the position from a frame-sampled holder; audio, generation and export never run
on Main.

## RP-9 Tests and previews
Unit tests: last-night selection, export from cache vs fresh, single session during export plus play, monotonic
progress, seek to segment and pulse beat, DiscGeometry keeps points inside the disc ellipse. Previews: player idle,
playing, buffering, dragging, export at each stage, spin at 0/90/180/270 degrees, reduced motion.
