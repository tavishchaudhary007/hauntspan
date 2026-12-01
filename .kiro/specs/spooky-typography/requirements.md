# Spooky typography - requirements

Two bundled fonts, used by role. Typography only: no layout, art, portrait, Stitched Monster
rendering, age calculation or watch app changes.

## ST-1 Fonts
- 1.1 `res/font/metalmania_regular.ttf` (Metal Mania, SIL OFL 1.1) and `res/font/specialelite_regular.ttf` (Special Elite, Apache 2.0), bundled. No downloadable fonts, no network code.
- 1.2 Licence files in `third_party/fonts/` (`MetalMania-OFL.txt`, `SpecialElite-LICENSE.txt`).

## ST-2 Roles
- 2.1 MonsterDisplay (Metal Mania): screen titles only (Trends, Breakdown, About, the Home title). 28 sp or more, never below 22 sp. Title case as written, never capitalised by code.
- 2.2 LabNotes (Special Elite): section headers, card titles, the Stitched Monster part card heading and state label, chart labels, the Ghost Doctor's name and message bubbles, short captions such as "Tap a part to see its habit."
- 2.3 Everything else (body text, numbers, values, buttons, settings, long paragraphs) stays on the default font.

## ST-3 Implementation
- 3.1 Both `FontFamily` objects are defined in `ui/theme/Type.kt`.
- 3.2 MaterialTheme Typography: displayLarge, displayMedium, headlineLarge, headlineMedium use MonsterDisplay; headlineSmall, titleLarge, titleMedium use LabNotes; the rest stay default. Letter spacing: MonsterDisplay 0.5 sp, LabNotes 0 sp. Line heights are at least 1.2 x the size so descenders do not clip.
- 3.3 The app's own styles (`PremiumType`) take the fonts from the same place: Title (MonsterDisplay), CardTitle, Section, Caption, ChartLabel (LabNotes). Screens use these styles; no ad-hoc font on titles or card titles.
- 3.4 Colours and glow of titles stay. LabNotes text is at least 4.5:1 and large MonsterDisplay titles at least 3:1 on every background, including the brightest light-ray backdrop. (Section headers use the secondary text colour for this.)

## ST-4 Accessibility
- 4.1 Font scale up to 200%: titles wrap, nothing clips, no text covers the monster or the pumpkin.
- 4.2 TalkBack reads the same words; only the look changes.

## ST-5 Credits
- 5.1 About screen credits have a Fonts line: "Metal Mania by Open Window (SIL OFL 1.1). Special Elite by Astigmatic (Apache 2.0)."
- 5.2 README.md has a Credits section naming both and linking to the licence files.

## ST-6 Tests
- Typography roles map to the right families; sizes and line heights; contrast on every background; fonts and licences present; no downloadable fonts.
- Previews of the Home, Trends, Breakdown, About and Ghost Doctor headers at 100% and 200% font scale. The app has a dark theme only, so there is no light variant.
