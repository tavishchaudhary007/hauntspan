# Collage Monster Backdrop: requirements

The Stitched Monster on Trends stands on a pop-art collage, like a cut-out pasted on a poster. The monster art, layers, masks, anchors and animations do not change.

- CB-1 The background `monster_bg_collage` is drawn full width behind the monster, ContentScale.Crop style, centred.
- CB-2 The monster's `ground_y` sits on the painted shadow line, 83% of the background's drawn height. His feet centre ((235+604)/2) sits on the background's horizontal centre. Both come from the background's drawn rectangle, not the screen.
- CB-3 The whole monster stays inside the box with a little headroom. If the box is too short or narrow, he scales down; his head is never cropped.
- CB-4 A cream (#F2E8D5, 100%) sticker outline is built from the base layer's alpha, dilated by 0.55% of the monster's drawn width, with anti-aliased edges.
- CB-5 It is drawn directly behind all monster layers, so it shows only as a rim: around the outer edge, between the reaching arm and the body, and around each boot. The arm's rim rotates with the arm.
- CB-6 The outline bitmap is built once per drawn size and cached. Never per frame.
- CB-7 A faint 1 px line (#2A1630 at 25%) lies just outside the cream rim.
- CB-8 Contact shadow on top of the painted one: a soft ellipse under each boot (1.3x the boot width, 0.18x as tall), plus a wider faint ellipse joining them. Colour #1A0D20, 55% at the centre fading to 0, radial gradient, tops touching the soles at ground_y.
- CB-9 It replaces the old contact_shadow.png drawing, the purple stage and the foot ovals. No cast shadow.
- CB-10 The shadow follows the idle weight shift by at most 2 dp.
- CB-11 Order, bottom to top: background (with its painted shadow), contact shadow, cream outline, monster base, lungs, heart, eyelids, bolt sparks, part highlights.
- CB-12 Disclosure: "Trends background collage generated with AI." in About (credits) and the README.
- CB-13 Reduced motion and battery saver: a static frame; outline and shadow still shown.
- CB-14 Part masks, taps, heart beat, breathing, blinking, sparks and the part card stay aligned with the new scale and position.
- CB-15 No network code. Home, Breakdown, About (except the credit line), the portrait and the watch app are untouched.

## Tests and previews
- Layout puts ground_y on the 83% line and centres the feet for 9:16, 9:20 and 3:4.
- Outline radius scales with drawn width. Outline fills the rim and the gap between shapes.
- Previews: phone, small phone, tablet, reduced motion.
