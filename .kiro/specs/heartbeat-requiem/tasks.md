# Heartbeat Requiem: tasks

| # | Task | Status |
|---|------|--------|
| 1 | Spec (requirements, design, tasks) | done |
| 2 | NightConstants + NightSpikeDetector (shared core) with property tests | done |
| 3 | RequiemText + RequiemShape + DemoNight (pure) with tests | done |
| 4 | RequiemConstants + RequiemSynth + RequiemWav with property tests | done |
| 5 | NightReader (Health Connect) + manifest read permissions | done |
| 6 | RequiemPlayer (AudioTrack, focus, unplug) + RequiemExport (WAV, FileProvider) | done |
| 7 | RequiemViewModel + RequiemCard + previews, wired below the monster on Trends | done |
| 8 | Phone check: real night, headphones unplug, focus loss, WAV plays elsewhere | todo |

Built notes:
- Tests: 8 detector tests and 8 requiem tests pass. One render takes about 2 s on the PC; the card
  renders on the first Play, Save or Share, not when Trends opens.
- Own `RequiemFileProvider` subclass, because a manifest cannot list the same FileProvider class twice
  and the Portrait's provider is left alone.
- Under reduced motion the playhead steps once a second and the ghosts do not flare (HR-5.2).
- Health Connect read of Samsung data depends on Samsung Health syncing into Health Connect; check on
  the phone (task 8).
- A spike's sample gap rule: a gap over 3 minutes ends a run, and a spike needs 2 minutes from its
  first to its last sample.
