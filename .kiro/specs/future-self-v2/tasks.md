# Future Self v2: tasks

- [x] T1 Two futures maths (`TwoFutures` in AgingMath.kt), Younger removed (FSV2-2.1-2.5) + tests
- [x] T2 `CallController` state machine (FSV2-1), wired into FutureSelfViewModel + tests
- [x] T3 Packed-alpha maths and shader, `GlTextureView`, `PackedVideoRenderer` (FSV2-3.2) + tests
- [x] T4 Lab: two timelines, voice profiles (declining 0.92 pace, 0.97 pitch), packed-alpha output, no room (FSV2-2.10, 3.1-3.2)
- [x] T5 Lab: script-video footage, 2-4 s segments, scheduler (no repeat in 30 s), damping 0.7x, mouth-only MuseTalk blend (FSV2-4) + tests
- [x] T6 Lab: `/status`, `DELETE /data`, under-18 refusal, never de-age, voice from the script video (FSV2-5.2, 8.3, 8.5) + tests
- [x] T7 Worker: `/lab/status` (session id query only), `DELETE /lab/data` + tests
- [x] T8 `LabStatus` parser + tests (FSV2-5.2)
- [x] T9 Procedural creases, stencil + feathered exclusion mask; textures moved out of assets (FSV2-9) + lip-polygon test
- [x] T10 Call screen, backdrop grade, two-player 400 ms crossfade, pill, bat-wing End (FSV2-2.6-2.9, 3.3-3.5, 6)
- [x] T11 Loading: The Reckoning (skippable) and the calm loop with hum (FSV2-5)
- [x] T12 End card with reminder (WorkManager notification), "Delete my future self", demo mode (debug) (FSV2-7, 8.3, 8.4)
- [x] T13 Previews: loading stages, call A, call B, mid-switch, reduced motion, end card, lab one-future
- [x] T15 Pumpkin placement, state blend and number timeline (`CallPumpkin.kt`) + tests (FSV2-11)
- [x] T16 Pumpkin in the call, fallback and end card + previews
- [ ] T14 Manual checks: phone install, Colab run of the new lab, 3 minute call, switch mid-sentence, dim light

## Not done (known gaps)
- Head motion scaled by speech energy while talking (FSV2-4.3): the talking clips reuse the idle loop's motion.
- Blinks every 2 to 6 s in the lab loop come from the user's footage, not a scheduler.
- Settings › Future Self: "Delete my future self" lives in the call menu; there is no Settings screen entry
  because the only settings live in About, which is out of scope.
