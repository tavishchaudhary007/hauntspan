# Light-ray backdrop (Trends and About) - spec

v1, 28 Nov 2026. Replaces the marquee arch backdrop (spec arch-backdrop, now superseded; its
code is removed). Home, Breakdown, the Portrait, cards, charts, navbar and ghosts stay as built.

## RB-1 Look (self-drawn, no copied images)
- RB-1.1 Near-black base #07050A.
- RB-1.2 One light source, horizontally centred, 35% down the screen.
- RB-1.3 16 soft volumetric rays bursting outward, of different widths and brightness, fading with
  distance and a little hazy (light through smoke), never hard-edged spokes.
- RB-1.4 A thin horizontal lens-flare streak through the source, brightest at the centre, fading
  to the screen edges.
- RB-1.5 Colour wheel on the rays: gold #FFB347, magenta #E040A0, violet #7B4DFF, cyan #2FE0E0,
  smoothly blended and closing back to gold. Gold near the source, colours further out.

## RB-2 Motion
- RB-2.1 The colour wheel sweeps clockwise around the source, one turn every 20 s.
- RB-2.2 The rays turn clockwise much slower, one turn every 90 s.
- RB-2.3 Each ray's brightness breathes on its own slow rhythm (periods 4 to 9 s, so at most 0.25
  pulses a second; the limit is 3).
- RB-2.4 Continuous: driven by `withInfiniteAnimationFrameMillis` from one start time, never a
  0-to-1 animation that resets. All motion uses sin/cos of (angle - k x time), so there is no seam at
  360 degrees and no restart. Time is kept as a Double and wrapped per term on its own period, so
  float precision never makes it step.
- RB-2.5 No flashing or strobing. 60 fps on the phone.

## RB-3 Drawing
- RB-3.1 Android 13+: one AGSL RuntimeShader: angle from the source, smooth periodic noise on the
  angle for the rays, hue from (angle - time), radial falloff, a horizontal streak term, haze.
- RB-3.2 Below Android 13: a pre-drawn ray bitmap (made once per size) rotated with graphicsLayer,
  plus a sweep-gradient colour layer rotating faster, blended additively (Plus). The sweep
  gradient's first and last colours are the same, so there is no seam.
- RB-3.3 Fixed behind the page content (does not scroll); the glass navbar blurs it as usual.

## RB-4 Readability
- RB-4.1 Dark scrim: 50% black at the top to 80% at the bottom.
- RB-4.2 Ray peak strength is capped so page text keeps 4.5:1 over the brightest ray at the
  source (unit test, with the scrim at the source's height). Charts and their teal, amber and red
  sit on the cards' solid background, so they are unaffected.

## RB-5 Still and pause
- RB-5.1 Animations off or battery saver: one still frame (time fixed).
- RB-5.2 The frame clock runs only while the page is resumed.

## RB-6 Checks
- RB-6.1 Watch 2 minutes: no hitch, no jump, no loop restart.
- RB-6.2 Charts and About text readable over the brightest rays.
- RB-6.3 Smooth scrolling; animations off gives a still frame.
- RB-6.4 Logged in docs/BUILD_LOG.md.

## Design
- `ui/components/RayBackdrop.kt`: `Modifier.rayBackdrop()` (placed before `verticalScroll`, like
  the arch one was) and pure `RayMath` (ray table, phases, hue wheel, intensity at a point; unit
  tested, used by both paths and the contrast test).
- Clock: `withInfiniteAnimationFrameMillis` loop under `repeatOnLifecycle(RESUMED)`; elapsed ms
  from the first frame as a Long, turned into wrapped phases: wheel = (t mod 20 s) / 20 s x 2 pi,
  rays = (t mod 90 s) / 90 s x 2 pi, each ray's breath = (t mod P_i) / P_i x 2 pi. Every use is
  inside sin/cos, so the wrap is invisible.
- AGSL (33+): uniforms size, source, wheelPhase, rayPhase, breath[16] packed as amplitude via
  per-ray phases, scrim. Ray field = sum over 16 rays of a soft Gaussian in angle
  (exp(-(1 - cos(a - a_i - rayPhase)) x sharp_i)), times breath_i, times radial falloff
  1 / (1 + r / r0), plus haze (low-frequency value noise on angle and radius). Hue: a 4-stop
  periodic palette from fract((a - wheelPhase) / 2 pi), blended toward gold near the source by
  smoothstep on r. Streak: exp(-(dy / h0)^2) x exp(-|dx| / w0). Output premultiplied, then scrim.
- Fallback (<33): ray bitmap = 16 soft wedges (radial gradients through wedge paths, blurred by
  drawing at quarter size and scaling up), rotated at the rays' speed; colour = sweep gradient
  (gold, magenta, violet, cyan, gold) masked by a radial gradient, rotated at the wheel's speed,
  drawn with BlendMode.Plus at a low alpha over the rays; streak = a static thin horizontal
  gradient; breathing = a slow overall alpha shimmer per quarter (4 groups) since rays are baked.
- Trends and About: swap `.marqueeBackdrop()` for `.rayBackdrop()`. Delete MarqueeBackdrop.kt and
  its test.

## Tasks
| # | Task | Status |
|---|---|---|
| 1 | RayMath (rays, phases, palette, intensity), unit tests (seamless at 360, continuous in time, breath rate, contrast) | done (6 of 6) |
| 2 | AGSL shader path (33+) | done (compiles on the phone at first use; a compile failure falls back to task 3) |
| 3 | Bitmap + sweep fallback (<33) | done |
| 4 | Modifier, clock, still mode, pause; swap into Trends and About; remove the arch code | done |
| 5 | Build (done); BUILD_LOG (done); phone check (2 minutes, readability, scrolling, animations off) | phone check left |

Built notes: the brightness cap is per pixel in the shader (linear luminance after the scrim at
most 0.06), so any text colour Premium.TextSecondary or brighter keeps 4.5:1 anywhere. Only the
page title sits outside the cards on Trends and About; all other text, charts and chips are on the
cards' solid background. The clock carries on from where it paused, so leaving and coming back
does not restart the motion.

## v2 (28 Nov 2026, user request: brighter, over the whole page)
- Rays 1.6x stronger, reaching about twice as far (falloff radius 0.45 of the height, gentler
  curve), core and streak brighter, plus a faint wash of the ray colour everywhere.
- Scrim lighter: 35% at the top to 55% at the bottom (was 50% to 80%).
- Brightness cap raised to linear luminance 0.15 after the scrim: the page title (TextPrimary),
  the only text not on a solid card on Trends and About, keeps 4.5:1 anywhere (tested). Card
  text, charts and chips sit on the cards' own background.
- Older-Android fallback alphas: rays 0.38, core 0.15, streak 0.10 (inside the new bound).

## v3 (28 Nov 2026, user: v1 brightness, very slightly brighter)
- Replaces v2's brightness: v1 plus about 10% (rays 1.0, core 0.88, streak 0.77), scrim 47% to
  77%, cap 0.066 (body text 4.5:1 again, tested).
- Kept from v2: reach to the whole page (falloff radius 0.45 of the height) and a fainter wash
  (0.04).

## v4 (28 Nov 2026, user: the very first brightness)
- Brightness back to v1 exactly (rays 0.9, core 0.8, streak 0.7, scrim 50% to 80%, cap 0.06).
- Still kept: reach to the whole page (radius 0.45 of the height) and the 0.04 wash.

## v5 (28 Nov 2026, user request)
- Also on Breakdown (Trends, About and Breakdown now share it). Home, the Portrait, cards, charts
  and navbar unchanged.

## v6 (28 Nov 2026, user: the exact first version)
- Look back to v1 exactly: brightness, scrim and reach (falloff radius 0.16 of the height, curve
  1.5), no colour wash. Pages: Trends, About and Breakdown (v5).
