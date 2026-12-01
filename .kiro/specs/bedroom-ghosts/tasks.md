# Bedroom Ghosts: tasks

| # | Task | Status |
|---|------|--------|
| 1 | Spec (requirements, design, tasks) | done |
| 2 | Pure core: GhostConstants, GhostModel, GhostMotion, GhostModeChooser, GhostText with tests | done |
| 3 | Add `ghost_spike.png` to `res/drawable-nodpi` | done (413 x 768, transparent) |
| 4 | Flat 2D bedroom scene, ghost card, TalkBack list, previews (0, 3, 7 ghosts, card) | done |
| 5 | Trends button, route, ArCoreApk check, optional AR manifest entries | done |
| 6 | SceneView AR scene: plane detection, tap anchor, billboards, errors, pause and release | done (compiles) |
| 7 | "Play that night's Requiem" from the card | done |
| 8 | Phone check: AR on a real bed, fallback, TalkBack, reduced motion, 30 fps | todo |

Built notes:
- SceneView `arsceneview` 2.2.1 (ARCore 1.43, Filament 1.52). 2.3.x needs Kotlin 2.2, core-ktx 1.17
  and Compose 1.10, which this app does not have.
- Billboards are SceneView `ImageNode`s turned to face the camera each frame. Each ghost has its own
  pre-tinted bitmap (cyan for mild, red for severe, 75% opacity), decoded at half size.
- AR taps on ghosts project each ghost to the screen and use a box at least 48 dp across
  (`GhostProjection`); taps before placing make the bed anchor.
- "Too dark" uses ARCore's light estimate (pixel intensity) and its insufficient-light reason.
- Demo mode shows three made-up spike nights (`DemoNight.ghostNights`).
- The night reader now reads Samsung Health as well as Health Connect (user request, 30 Nov). When
  both have a night, the one with more heart-rate samples is used. This also feeds the Requiem card.
