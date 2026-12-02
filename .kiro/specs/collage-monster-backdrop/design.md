# Collage Monster Backdrop: design

## Files
- `ui/trends/monster/CollageLayout.kt`: pure layout. Background drawn rect (cover, centred); line = top + 0.83 x height; monster scale = min(feet share 0.42 of drawn width, room above the line minus 3% headroom, 92% of box width); origin puts feet centre on the middle and ground_y on the line.
- `ui/trends/monster/StickerOutline.kt`: `StickerOutline` (exact Euclidean distance transform, coverage = clamp(r + 0.5 - d), faint line = 25% x clamp(r + 1.5 - d), composed in one ARGB array) and `ContactShadow` (ellipse geometry, 2 dp shift cap).
- `StitchedMonster.kt`: the box is as tall as the background's shape at the section width. The background and the monster draw in one `drawWithCache`; the monster draws inside `translate(origin)`. Taps, the part card and TalkBack boxes subtract the same origin and use the monster's drawn width.
- `res/drawable-nodpi/monster_bg_collage.png` (the supplied art; a webp of the same name can replace it).

## Notes
- Boot extents come from the base layer's alpha 35 px above the soles: left boot 0 to 23.6% of the feet span, right boot 66.9% to 100%.
- The rim is built from `baseNoArm` (the arm cut out) and `armPiece`, so the arm's rim follows its lift. Both live on `MonsterLayers.rimCache`, which is replaced when the layers are decoded at a new size.
- The painted ellipse in the background is at 83% of its height; the contact shadow's tops sit on ground_y, which is that line.
- The section is as wide as the Trends column, so the background is full width of the section, not edge to edge of the screen.
