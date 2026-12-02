# Future Self call framing and backdrops v2

Replaces the "Fallback Call Framing Fix" request. No ML Kit segmentation. Does not touch Home, Trends, Breakdown,
About (except the AI credit line) or the watch app. The under-18 refusal stays.

## BD-1 On-device fallback call
1. The captured photo is shown as it is, with its own background. No ContentScale.Crop zoom (the old 1.15x cover).
2. Framing from the face box grown for the hair: the whole head inside the frame with at least 8% of the frame
   height above it, never cut through the face. When filling the screen cannot keep that, the whole photo fits.
3. Never more than 1.0 screen px per photo px.
4. Empty bars are filled with a blurred (about 40 px), slightly dimmed copy of the same photo. No new backdrop.
5. EXIF rotation and the front camera: the capture already rotates frames by the camera's rotationDegrees; the
   photo is shown as captured.
6. The existing pumpkin, on the topmost layer, top right: 18% of the screen width, 16 dp below the status bar
   inset and 16 dp from the right edge; shows looksAge; a 200 ms fade on an A/B switch; moves to the top left
   when it would cover the face box.
7. No candlelight, flicker or lighting animation on the person or the photo. Ageing (wrinkles, greying) stays,
   with the lip, eye and nostril exclusion. The A/B switch keeps the 400 ms face crossfade.
8. No network code in the fallback.

## BD-2 Real (Colab) call
1. The dark AGSL backdrop is replaced by `drawable-nodpi/future_call_backdrop` with `assets/future_call_backdrop.json`
   (seat_center_x, seat_top_y, seat_width as fractions of the image).
2. Full-bleed like ContentScale.Crop, anchored so the seat stays on screen on every aspect ratio.
3. The pumpkin sits on the seat: bottom on seat_top_y, centred on seat_center_x, width = seat_width, with a soft
   contact shadow. It does not float, bob or fly.
4. The pumpkin may keep a gentle inner glow; nothing flickers on the person. Reduced motion: static glow.
5. The person (packed alpha) stays on top, framed as now. If the seat would be behind the face box, the person
   slides sideways; the face is never covered.

## BD-3 Tests, previews, credit
1. Framing keeps the full head with the margin and never upscales, for portrait, landscape and small photos.
2. The corner pumpkin never intersects the face box.
3. The seated pumpkin's bottom equals seat_top_y on 9:16, 9:20 and 3:4.
4. Previews: fallback A and B, letterbox fill, real call with the seated pumpkin, reduced motion.
5. "Future Self call backdrop generated with AI" in the About credits and the README.
