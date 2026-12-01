# Stitched Monster (Trends): tasks

v1 tasks 1-7 (hand-drawn body) are done and superseded by v2; v2 (single painted image) is
superseded by v3 (layered art).

| # | Task | Status |
|---|------|--------|
| 8 | Spec v2 | done |
| 9 | MonsterRegions (polygons, hit test, bounds); overlay tool; tune regions | done |
| 10-12 | v2 single-image drawing, card, TalkBack, debug overlay | done, then replaced by v3 |
| 14 | Spec v3 (layers, anchors, motion) | done |
| 15 | Layers into res/drawable-nodpi, anchors JSON into assets; remove stitched_monster.png | done |
| 16 | MonsterAnchors (parse, crops) + MonsterMotion (heart, lungs, blinks, sway, lightning) | done |
| 17 | Decode layers once at display size; draw in order; per-region states; un-swayed taps | done |
| 18 | Tests (anchors, rhythm, breathing, blinks, lightning seed, still frame) + previews | done (15 of 15) |
| 20 | v4 standing idle: replace sway with breathing rise, weight shift, settle; shadow width; tests | done |
| 19 | Phone check: look, 60 fps, taps while moving, TalkBack, still mode | todo (phone not connected) |

## v5 (masks, rim glow, spotlight)

| # | Task | Status |
|---|------|--------|
| 21 | Spec v5; masks into res/drawable-nodpi; anchors JSON with part_masks | done |
| 22 | MonsterAnchors part_masks; MonsterMasks (grid, hit test, ring, edge samples) | done |
| 23 | MonsterGlow (colours, alpha per state, spotlight fade, sweep, first-visit rule) | done |
| 24 | Draw: mask decode, glow bitmaps, state patches, spotlight, seams from mask edges | done |
| 25 | Tap with mask hit test, haptic, first-visit sweep and caption (DataStore); remove MonsterRegions | done |
| 26 | Tests and previews | done |
| 27 | Phone check | todo (phone not connected) |

- [x] 22. Stage: purple wall/floor behind the monster, two foot shadows, no white stitch marks (29 Nov 2026)

- [x] 23. Whole Trends page in the stage purple; patched and failing glows dimmed (29 Nov 2026)
