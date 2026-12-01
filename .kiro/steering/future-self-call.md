# Future Self Call contract

Applies to every change under `app/.../futureself/`, `app/.../ui/futureself/`, the Ghost Doctor
entry button and the Worker `live_token` action. Spec: `.kiro/specs/future-self-call`.

## Privacy
- The selfie, landmarks and hair mask never leave the phone. They live in app-private storage
  (`filesDir/future_self/`), are excluded from backup, and "Delete my photo" removes them.
- During a call only the user's voice, typed chip text and tool results (aggregates, day-level dates,
  as in `.kiro/steering/ghost-doctor-tools.md`) go to Gemini Live. No raw health data, no photo.
- Consent comes first and names the free-tier data use in plain words. No call starts without it.

## Keys and tokens
- The Gemini key stays a Worker secret. The phone only ever holds a single-use ephemeral token that
  expires in minutes and is locked to the Live model and generation config.
- The Worker never logs or stores request or response bodies or tokens.

## Numbers
- Every number the future self says comes from a ToolRegistry tool result in the call. Ages shown on
  screen come from the engine through `FutureAges`, never from the model.
- Engine maths is not changed here. Aging intensity and timeline ages live in `AgingMath` constants.

## Motion and limits
- Reduced motion or battery saver: mouth movement only; timeline switches are instant.
- One call lasts at most 5 minutes (goodbye at 4:30). One reconnect with session resumption, then
  the call ends.
- Screens that show an aged face also show "Not a prediction. A wellness reflection."

## Realistic call (spec future-self-realistic)
- The lab (Colab) is reached only through the Worker's `/lab` routes. The phone never holds the lab
  URL or lab token; the Worker adds `X-Lab-Token` from its secrets and copies only safe headers.
- Uploads (photo, 10 s video, voice sample, consent clip) go to the lab once, with consent, and are
  deleted from the phone after setup. The lab keeps them only in its session folder, wipes after
  2 hours, on DELETE and at shutdown, and logs nothing.
- Voice cloning needs the spoken consent line ("I'm [name], and I agree to Hauntspan cloning my voice
  for my own future-self calls."). Clone only the person who recorded it, only for their own calls.
- Aging keeps the user's identity: the model re-renders only the aligned crop of their own photo and
  pastes it back. Never generate a different face.
- FADING has no licence and stays opt-in. Record any new model and its licence in
  `third_party/NOTICE.md` before using it. No weights in the repo.
- The brain is Gemini Live with text output and the ghost-doctor-tools functions; numbers only from
  tools. Chip answers are engine lines, cached by `ClipKey`, so stale numbers never play.
- If the lab is down, not set up, or a sentence takes over 20 s, that turn is answered on the phone by
  candlelight. The on-device call must keep working without the lab.
- The realistic call screen shows "AI-generated likeness of you. Not a prediction."
- "Delete my face and voice" deletes the lab session, local clips, recordings and the photo.

## Future Self v2 (spec future-self-v2)
- Two futures only (A and B); no Younger. Ages come from `AgingMath.build` / `FutureAges.looks`; never
  change the engine maths. looksAge is the one number shown on the caption, the pumpkin and the end card.
- Only `CallController` opens or closes a call. Never start a call from a composable's effect, and never
  end it on dispose (rotation). Hang-up goes through the end card.
- The lab outputs packed alpha (colour left, matte right). The app draws the person over the ray
  backdrop and the Home pumpkin; do not composite a room in the lab again.
- Reuse the Home pumpkin through `StageCompositor.build`; never copy its art or change Home.
- Nothing ages the lips, eyes or nostrils: keep the stencil and the feathered mask in `FaceCreases`.
- The lab refuses faces that look under 18 and never de-ages.
