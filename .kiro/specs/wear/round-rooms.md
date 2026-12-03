# Nine rooms, round and native (Wear OS)

User approval 3 Dec. UI only: no change to the room data, the age maths, the sync, the watch face, the Tile, the complication, the shared
scoring logic or the phone.

## Dependency decision
- Wear Compose Material 3 1.5.0 needs AGP 8.6.0 (its AAR metadata: `minAndroidGradlePluginVersion=8.6.0`, `minCompileSdk=35`) and Compose
  UI 1.8. The shared build is AGP 8.5.2 with the 2024.05 Compose BOM, so Material 3 and `TransformingLazyColumn` would need a shared
  upgrade. Per the user's rule: ScalingLazyColumn from Wear Compose foundation 1.4.1 with Wear Material (2) 1.4.1 components, no mixing.
- Added for the watch module only: `androidx.wear.compose:compose-ui-tooling` 1.4.1 (the Wear preview annotations) and the Compose
  preview tooling from the existing BOM. Same versions as today; the phone is not affected.

## Requirements
- RR-1 One ScalingLazyColumn: the pumpkin page first (its bob, flicker and tap to open the phone unchanged), then a header ("Haunted
  House", the equivalent age), then the nine rooms. Items narrow and shrink toward the top and bottom edges (the default scaling).
- RR-2 Scaffold with curved TimeText, a curved PositionIndicator bound to the list, and the top and bottom vignette. Touch, crown and
  bezel scroll the list (the list's own rotary behaviour, which uses the system's haptics setting).
- RR-3 Room card: a capsule (stadium) shape in the haunted palette. Line 1: room in small caps and the state words in the state colour.
  Line 2: the name, up to 2 lines. Line 3: the value and the years, the years in the state colour. Every line has maxLines and
  TextOverflow.Ellipsis; text uses the Wear typography (follows the font size). All five fields always show.
- RR-4 Tap opens the room's detail: a ScalingLazyColumn with everything in full, wrapped, never ellipsized: room, name, value, years,
  state, then a "House summary" block (equivalent age, range, ghost text, "Summary updated <time>"), and an "Open on phone" chip.
  Swipe right returns to the list at the same scroll position.
- RR-5 Empty and stale data keep today's words ("Open Hauntspan on your phone"; "The spirits haven't visited lately" and "last known
  age N"), as a clear card, never a blank one.
- RR-6 Round and square: the side padding follows `isScreenRound`, so nothing is clipped by the circle.
- RR-7 Previews with @WearPreviewDevices and @WearPreviewFontScales for the list and one detail screen.
- RR-8 Room icons: a proposed mapping first (below), added only after the user approves it.

## Proposed room icons (not added)
| Room | Habit | Icon |
|---|---|---|
| Bed Chamber | Sleep | crescent moon over a pillow |
| Clock Tower | Sleep consistency | clock face |
| Grounds | Steps | footprints |
| Furnace | Zone 1-3 minutes | low flame |
| Fire Spire | Zone 4-5 minutes | tall flame |
| Armory | Strength | dumbbell |
| Sanctum | VO2max | lungs |
| Pulse Crypt | Resting heart rate | heart with a pulse line |
| Crucible | Lean mass | cauldron |
One line weight, drawn in the room card's text colour (no extra colours), 20 dp.

## Data the watch would need for the phone's full metric detail (not built)
Per room: the target or healthy range, the habit's unit and current raw value as a number, the 7- or 30-day trend, the data source and
its last sync time, the "why it matters" line, the next-step advice, and whether the value is estimated. That is a change to `WatchRoom`
and the phone's `WatchSync`, which the user has not approved.

## Tasks
- [x] 1. Dependency check (above).
- [x] 2. List, cards and detail (`WatchRooms.kt`), `MainActivity` hosting them; previews; unit tests for the text helpers.
- [ ] 3. Build; screenshots on the watch or emulators when one is available.
