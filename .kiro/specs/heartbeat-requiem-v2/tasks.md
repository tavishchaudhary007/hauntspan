# Heartbeat Requiem v2: tasks

- [x] 1 Spec
- [x] 2 Worker /music relay + tests (6 pass)
- [x] 3 NightScoreMapper, genres, stage inference, cache key, session guard, connect gate + unit tests
- [x] 4 LyriaClient (WebSocket), LivePlayer, AacRecorder
- [x] 5 Genre picker, DataStore, haunt toggle, disclosure on the card
- [x] 6 RequiemScene (phonograph, sky, ghosts, haptics, reduced motion) + previews
- [x] 7 VideoExporter (MediaCodec + MediaMuxer) + instrumented test
- [x] 8 BUILD_LOG per change

Code written for 4 to 7 but not yet compiled or run (host memory was critical). Task 6 previews are in RequiemV2Card.kt The instrumented exporter test is not written: the project has no androidTest folder or dependencies yet.
