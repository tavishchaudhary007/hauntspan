# Design

- `futureself/CallFraming.kt` (pure, tested): `headBox` (landmark box, +45% of the face height above for hair,
  +12% each side), `fallback` (fill scale capped at 1.0, head centred and its top put at the 8% margin, clamped so
  the photo still covers the view; if the head would be cut, fit the whole photo), `cornerPumpkin`, `backdrop`
  (cover scale, centred, shifted sideways only to keep the pumpkin inside the view; pumpkin box from the seat) and
  `personShift`.
- `AgingRenderer`: the matrix maps photo px through `CallFraming.fallback` (computed in onSurfaceChanged) with the
  same small sway, breathing and nod about the face; `pose.flicker` is always 1; the photo pass is opaque inside
  the photo and the view clears to transparent, so the letterbox fill shows only in bars.
- `CallContent` (fallback): black, the letterbox fill (a 1/28 size copy of the photo drawn with Crop, tinted 35%
  black), the GL face, the call overlay, then `CornerPumpkin` on top. The backdrop, the floating pumpkin and the
  candle vignette are no longer used by the fallback.
- `CornerPumpkin`: the Home pumpkin art (`rememberPumpkinArt`, built for both futures ahead of time) in a Crossfade
  of 200 ms keyed on the timeline.
- `PaintedBackdrop` (real call): draws the image at the `backdrop()` rect, a radial contact shadow and the pumpkin
  art. The art is cropped at 1.15x the pumpkin radius, so the drawn box is 1.15x the seat width and is dropped
  until the pumpkin's own bottom (93.5% down the crop) meets the seat. The only motion is a slow inner glow.
- `LabCallContent`: `PaintedBackdrop` replaces `CallBackdrop` and `CallPumpkin`; the candle vignette is removed; the
  person layer gets `translationX = personShift(face, pumpkin)` where the face is the top 32% of the matte box.
- The backdrop image arrived as a PNG in the chat; it is stored as `future_call_backdrop.png`. A `.webp` of the same
  name would clash: keep one.
