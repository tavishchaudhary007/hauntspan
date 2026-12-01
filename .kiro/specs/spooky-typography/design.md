# Spooky typography - design

- `ui/theme/Type.kt`: `MonsterDisplay`, `LabNotes` (FontFamily over `R.font.*`), `MONSTER_DISPLAY_MIN_SP`, and `WatchAgeTypography` (the Material roles). `Theme.kt` passes it to `MaterialTheme`.
- `ui/theme/Premium.kt` (`PremiumType`): `Title` becomes MonsterDisplay 28 sp (was 26 sp thin sans) with line height 38 sp; new `CardTitle` (LabNotes 18 sp), `Caption` and `ChartLabel` (LabNotes); `Section` becomes LabNotes with the secondary text colour. Hero, Number, NumberSmall, Body and Small are unchanged.
- Screens: titles already use `PremiumType.Title`, so Trends, Breakdown, About and the metric page pick the font up with no edit. Dialog and setup headings ("Your age", "Set up my portrait") move to `CardTitle`. Chart labels use `ChartLabel`. The Ghost Doctor name and bubbles set `fontFamily = LabNotes` and a taller line height. The Stitched Monster caption, hint and state value use LabNotes.
- About: `FONT_CREDITS` line added to the licences card. README: Credits section.
- Scale 200%: sizes are sp; Title wraps; line heights are sp so they scale too.
- Previews: `ui/theme/TypographyPreviews.kt` (header samples at fontScale 1 and 2).
- Contrast test uses `RayMath.capAndScrim` to cover the brightest backdrop pixel.
