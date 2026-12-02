# Requiem screen, heart-driven music, lag fix, neck sparks, no layout shift

Replaces parts of `heartbeat-requiem-v2` (the Trends card, the night-only mapping, the 90 s piece) and
`stitched-monster` (spark draw order). Does not touch the Breakdown portrait or the watch app. On Home only
layout-shift fixes.

## RQ-1 Heartbeat Requiem on its own screen
1. Trends no longer holds the Requiem player. In its place: one doorway card of fixed height (72 dp) with a
   phonograph icon, "Heartbeat Requiem", the resting heart rate ("64 bpm", or "-- bpm" while loading, same
   width) and a chevron. Tapping it opens the route `requiem`.
2. `RequiemScreen`: full screen, back arrow. Top: the phonograph and graveyard scene. Middle: the live
   heartbeat line (the heart-rate trace being played). Bottom: genre picker, haunt layer toggle, Play/Stop,
   Export MP4.
3. Leaving the screen stops playback and closes the Worker session. Back returns to the same scroll spot on
   Trends (saved scroll state of the back-stack entry).

## RQ-2 The music follows the heart
1. A heart pulse layer, always on, made on the phone with no network: a soft lub-dub on a beat grid driven by
   the user's heart data. It is in every genre, in the live Lyria piece, in the cached replay and in the
   offline fallback.
2. Data: today's heart-rate series (midnight to now) from Samsung Health or Health Connect; when today has
   fewer than 30 samples, last night's. Downsampled to one value per 10 s (mean of the bucket, gaps filled
   by the last value).
3. The piece is 120 s and walks the whole series: piece second `t` reads the series at `t / 120` of its
   length. The beat interval at each beat is `60 / hr` seconds of that point, so the pulse rises and falls
   with the real day.
4. Lyria tempo: bpm = resting HR (10th percentile of the series) clamped to 60..140, set once at the start and
   never changed mid-stream.
5. Heart to music, one update every 8 s (15 updates), each sent 2.5 s early:
   - density and brightness rise with that window's mean HR relative to resting (0.2..0.8, smoothed);
   - time in zone 4-5 in that window (HR >= 80% of heart-rate reserve, HRmax by Tanaka from the user's age)
     adds a tension prompt with weight 0.2..0.6;
   - low HRV, when the data has it, darkens the prompt. The phone has no HRV in these series, so this layer
     is inactive and documented as such.
6. Mix: the pulse peaks at -6 dBFS and the music is scaled to 0.8, so the pulse sits just above the music. When
   the haunt layer is on, the pulse is ducked by 1.5 dB.
7. On screen: "Tempo follows your heart: 64 bpm resting, peaked at 152". The heartbeat line pulses on each
   lub-dub, read from the same beat list the audio uses.
8. Tests: beat times match the series (within 20 ms); bpm clamp; HR stats to density, brightness and prompt
   weights.

## RQ-3 Lag
1. Profile and log findings in design.md. (The PC had no phone attached and no Android Studio profiler
   session; findings come from reading the code and, when a phone is attached, `dumpsys gfxinfo`.)
2. Audio receive, decode, mixing, encoding and the WebSocket never run on Main. AudioTrack in streaming mode
   with a ring buffer of about 2 s.
3. The visuals read playback time, level and beat state from a plain holder once per frame; no Compose state
   is written per audio chunk.
4. No allocations per frame in the scene: Paths, Paints, arrays and text layouts are reused; bitmaps cached.
5. The screen does not recompose per frame or per chunk (stable inputs, draw-phase reads, derivedStateOf).
   Lazy lists have keys and contentType.
6. Visual frames capped at 60 fps, 30 fps on battery saver; paused while the screen is not resumed.
7. MP4 export runs in a WorkManager job with a progress notification; the UI never blocks.
8. Baseline Profile for Trends and RequiemScreen; a Macrobenchmark that opens Requiem and plays 10 s.
9. Target: no dropped frames in normal playback on a mid-range phone, main-thread work per frame under 8 ms.

## RQ-4 Neck bolt sparks from behind
1. The spark layer draws below the monster base layer, so the head and neck hide where sparks start.
2. Spark origins sit 5 canvas px behind each bolt tip (toward the neck centre line), inside the opaque
   silhouette; sparks become visible only as they clear it. A faint glow may spill around the neck edge.
3. Nothing from the spark layer draws over the face, eyes or chest.
4. Order: background, contact shadow, sparks, monster layers. (The cream outline was removed earlier at the
   user's request and stays removed.)
5. Reduced motion: one static faint glow behind each bolt, no sparks.
6. Test: every spark origin is inside the base layer's opaque area.

## RQ-5 No layout shift
1. Nothing on any screen jumps or pushes other content after it first appears. Layout and spacing only; no
   visual change.
2. Space for late content is reserved at its final size (images, monster, pumpkin, charts, cards); placeholders
   are exactly the final size.
3. Nothing is inserted above what the user is reading; banners and errors overlay.
4. Metal Mania and Special Elite are bundled in res/font (no downloadable fonts).
5. Changing numbers (ages, bpm, timers) use tabular figures so neighbours do not move.
6. Appearance animates with alpha or translation, not height, unless the user tapped to expand.
7. Lazy lists: stable keys, contentType; scroll position restored on return.
8. Ghost Doctor: new messages and the typing row never move earlier messages; keyboard handled by inset padding.
9. Every shift found and fixed is listed in design.md.
10. Tests: main elements' bounds at first frame equal their bounds after data loads.
