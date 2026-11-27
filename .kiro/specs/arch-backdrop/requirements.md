# Marquee arch backdrop (Trends and About) - spec

v1, 28 Nov 2026. A new background for the Trends and About pages only. Home, Breakdown, the
Portrait, the navbar, the cards, the charts and the ghosts stay exactly as built.

## AB-1 Look (self-drawn, no copied images)
- AB-1.1 A tunnel of 7 concentric semicircular arches seen head-on, like an old theatre stage,
  each smaller than the last, all sharing one vanishing point at the lower centre of the arch area.
- AB-1.2 Each arch: a thin brushed dark-gold band lined with small warm marquee bulbs (#FFC46B,
  soft glow). Bulbs get smaller and dimmer toward the centre.
- AB-1.3 A soft warm glow at the far end of the tunnel; a faint glossy floor below that reflects
  the bulbs as blurred vertical streaks.
- AB-1.4 Base colour near-black with a hint of #29182E.

## AB-2 Placement
- AB-2.1 Fixed behind the page content (does not scroll). The arches sit centred in the top half
  of the screen.
- AB-2.2 The glass navbar blurs it like the rest of the page (it is drawn inside the page, which
  is what the navbar's blur reads).

## AB-3 Readability
- AB-3.1 A dark gradient scrim over it: 55% black at the top to 80% black at the bottom.
- AB-3.2 Text on the page keeps at least 4.5:1 contrast at the brightest point of the backdrop
  (checked by a unit test with the scrim applied). Charts keep their teal, amber and red.

## AB-4 Motion
- AB-4.1 Bulbs twinkle slowly and at random: each fades over 1 to 3 s, never in sync, never a
  flash (brightness stays between 70% and 100%, no jumps).
- AB-4.2 Animations off or battery saver: a still image, no twinkle.
- AB-4.3 Paused when the page is off screen.

## AB-5 Drawing and cost
- AB-5.1 Drawn in Compose Canvas, so it is sharp on every screen. The static parts (base, arches,
  bulbs at rest, far glow, floor and streaks) are cached in one bitmap per size.
- AB-5.2 Each frame only redraws the bulb glows on top of the cached image (one small soft dot per
  bulb, no allocation per frame).

## AB-6 Checks
- AB-6.1 Trends charts and About text readable on the darkest and brightest parts.
- AB-6.2 Smooth scrolling on the real phone.
- AB-6.3 Animations off gives a still frame.
- AB-6.4 Logged in docs/BUILD_LOG.md.

## Design
- `ui/components/MarqueeBackdrop.kt`: `MarqueeBackdrop(modifier)` composable plus pure
  `MarqueeGeometry` (arch radii, bulb positions, sizes, dim factors, twinkle phases; unit tested).
- Geometry: vanishing point at (0.5 w, 0.47 h). Arch k (0 = outer) radius r_k = R x 0.78^k,
  R = 0.56 w; each arch is a half circle (180 deg) above the vanishing line, plus short straight
  legs down to the floor line. Bulbs every ~22 dp of arc on the outer arch, fewer on inner ones;
  size 3.2 dp x (0.85^k), brightness 1.0 x (0.82^k).
- Bulb: a small solid dot (#FFC46B, cached) and a live soft glow (radial gradient brush made once,
  drawn scaled and with alpha per bulb). Twinkle: level = 0.85 + 0.15 x sin(2 pi t / T_i + p_i),
  T_i random in 2..6 s (so each fade is 1 to 3 s), p_i random.
- Far glow: warm radial gradient at the vanishing point. Floor: from the vanishing line down,
  a dark gloss gradient; each bulb in the outer 3 arches gets a blurred vertical streak below the
  floor line (low alpha, tall thin gradient).
- Scrim: vertical gradient 0.55 -> 0.80 black, drawn over everything in the backdrop.
- Trends and About: root `Column` keeps its content; it moves into a `Box` with the backdrop first
  and the content's background made transparent (Premium.Void stays as the backdrop's base).
- Still mode: animations off (ANIMATOR_DURATION_SCALE 0) or battery saver (listened to, like the
  glass bar). Clock runs via `withFrameNanos` under `repeatOnLifecycle(RESUMED)`.

## Tasks
| # | Task | Status |
|---|---|---|
| 1 | MarqueeGeometry + twinkle, unit tests (no sync, range, contrast with scrim) | done (4 of 4) |
| 2 | MarqueeBackdrop: cached static layer, live bulb glow, still mode, pause | done |
| 3 | Behind Trends and About (a modifier placed before verticalScroll, so it stays fixed) | done |
| 4 | Build (done); BUILD_LOG (done); phone check (readability, scrolling, animations off) | phone check left |

Built note: to keep page text at 4.5:1 over the brightest spot, bulb cores are drawn at 55% and
their glow at 45% under the 55% scrim (test: TextSecondary 4.7:1 there). Text in cards sits on
the cards' own solid background, so it is unaffected.

## v2 (28 Nov 2026, user request)
- Bulbs very bright, like the pumpkin's age digits, in its colours: white-hot #FFF4B0 core, golden
  #FFC63A glow, orange #FF8A1E edge.
- Arches at the top only (vanishing point at 25% of the height); the rest of the page is a
  gradient from #29182E to black.
- Scrim: 15% black over the arches only (replaces AB-3.1's 55% to 80%).
- AB-3.2 now holds below the arches. Where page text crosses a bulb core at the top, contrast is
  about 1.2 to 1.4:1 (recorded by a test), a known trade-off of the brighter bulbs.

## Superseded (28 Nov 2026)
Replaced by the light-ray backdrop, spec .kiro/specs/ray-backdrop. The arch code is to be removed.
