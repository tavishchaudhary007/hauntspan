# Real call: bigger, higher face (lab call only)

User request and approval 3 Dec. Display side only. The on-device call, the lab, caches, controls, captions, the porch, the pumpkin and
the colour grade do not change.

- RF-1 The person is drawn about 15-20% bigger than `CallFraming.labPerson`'s fit (start `Face.SCALE` 1.18) with the face centre at
  about 42-45% of the call area (start `Face.CENTER_Y` 0.435 of screen top to the controls' top). Both are starting values, in one
  place (`CallFraming.Face`). The face never goes lower than it was.
- RF-2 The face is the top `FACE_SHARE` (32%) of the matte box: an approximation, since the lab sends no face landmarks. A long hairstyle,
  a tilted head or a raised hand moves the real face away from it.
- RF-3 A cut edge of the photo (the matte reaching the picture's bottom, or a side) stays at least the drift (3 px) plus 4 dp beyond the
  FULL screen edge, not the controls' top (they are see-through). If the target would show it, the scale grows just enough (never past
  `Face.MAX_UPSCALE` 2.4 screen px per picture px); if that is not enough, the face sits lower (the closest safe result).
- RF-4 The head top stays below the age and timer (status bar + 64 dp); the chin stays above the controls; the person stays centred
  sideways unless one side is a cut edge.
- RF-5 One fit for every clip (idle, filler, thinking, speech, cached greetings and chip answers, both futures): it is made from the one
  matte box measured on the idle clip, before the first frame is drawn, so the face never jumps between clips.
- RF-6 The pumpkin seat, the backdrop crop and the colour grade keep using the old fit, so they do not move or change.
- RF-7 The idle clips carry a breathing stretch (0.3-0.5% of the height about the bottom row, made by the lab); speech clips do not. The
  head can sit up to about 0.5% of the picture height (about 9 screen px on an S24) lower in a speech clip than at the top of a breath.
  This is the lab's, not the framing's, and is unchanged.
- RF-8 Tests over 9:16, 9:19.5, 9:21 and a small phone, six body crops and both source sizes; before and after screenshots of a real
  call on the phone.

## Tasks
- [x] 1. `CallFraming.Face`, `labFace`, `FaceFit`, `FaceLimit`; `LabCallContent` draws with it, scene and grade keep the old fit; one log
      line per call (`LabCall framing: ...`).
- [x] 2. `RealCallFramingTest` (5); `RealCallFixesTest` still passes.
- [ ] 3. Before and after screenshots of a real lab call on the phone (idle, speech, filler), both futures; tune the two values.
