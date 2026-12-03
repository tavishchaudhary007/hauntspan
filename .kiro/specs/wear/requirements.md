# Hauntspan for Wear OS: requirements

Target: Galaxy Watch8 Classic (Wear OS 6, One UI 8 Watch). A watch app, a watch face, a Tile and a
complication, all showing the pumpkin from the phone stage. The watch computes nothing.

Unchanged: ghosts, the phone's age model, triggers, ghost doctor and stage code. The only phone change
is a sync step.

## WR-1 Setup
- WR-1.1 New `:wear` module in this project. Same applicationId (`com.watchage`, `.debug` suffix on
  debug builds like the phone) and the same signing key, so the Wearable Data Layer pairs them.
- WR-1.2 Compose for Wear OS for the app screen. minSdk 30 (Wear OS 3); tested on Wear OS 6.

## WR-2 Sync (phone to watch)
- WR-2.1 Whenever the phone updates the age or the night signals, it puts one DataItem at
  `/hauntspan/summary`: age, likely range (low, high), pace, ghost count, bad-night flag, demo flag,
  updated-at time. Nothing else: no raw health data, no history.
- WR-2.2 The same DataItem carries a pumpkin Asset: the phone composites the baked pumpkin and the two
  digit crops for the current age (body + digits + inner glow at full level) into one round PNG,
  454 x 454 px, black outside the circle. A second, dim outline-only version is sent for ambient
  (see WR-4.3).
- WR-2.3 The watch caches the last values and images on disk, so it works with the phone away.
- WR-2.4 If the cached data is more than 2 days old, the watch shows "The spirits haven't visited
  lately" with the last known age.

## WR-3 Watch app
- WR-3.1 Opens straight on the pumpkin, full screen, pure black around it.
- WR-3.2 Gentle bob (a few dp, slow eased sine) and candle flicker like the phone: steady after good
  sleep, irregular after a bad night, at most 3 flashes a second. Off when animations are off.
- WR-3.3 Small text below the pumpkin: likely range and ghost count ("3 ghosts this week",
  "no ghosts this week").
- WR-3.4 Tap opens the phone app's Home (RemoteActivityHelper).

## WR-4 Watch face
- WR-4.1 Watch Face Format, because Wear OS 6 only installs WFF faces. WFF cannot run app code, so the
  pumpkin and the age are baked into the face as images (the face never linked to our complication
  on the Watch8). `tools/update_watchface_age.ps1` refreshes them when the age changes. It is a
  separate, code-free `:watchface` module (`com.watchage.watchface`).
- WR-4.2 Active (screen on): the full pumpkin with the age, and the time as thin analog hands
  (hour and minute) over it.
- WR-4.3 Flicker: every time the screen turns on (wrist raise, tap), a short candle flicker plays for
  about 3 seconds, then the face holds still. Only the age flickers; the pumpkin stays still. Built as a WFF animated overlay that plays when it
  becomes visible (`AnimationController play="ON_VISIBLE"`, hidden after playing). At most 3 flashes
  a second.
- WR-4.4 Always-on (ambient): the glowing age and the hands (a little dimmer), on black. No pumpkin,
  no flicker, no animation.

## WR-5 Tile and complication
- WR-5.1 Tile: small pumpkin image, age, range and ghost count. Tap opens the watch app.
- WR-5.2 Complication data source: SHORT_TEXT with the age ("43"), SMALL_IMAGE (the pumpkin, with the
  outline image for ambient) and PHOTO_IMAGE (the full pumpkin, used by our watch face).
- WR-5.3 Tile and complication refresh when new data arrives from the phone.

## WR-6 Checks
- WR-6.1 Unit tests: the summary codec (phone and watch agree), the staleness rule, the flicker limit
  (at most 3 flashes a second), and the ghost-count text.
- WR-6.2 Real watch over wireless ADB (Developer options: ADB debugging and Debug over Wi-Fi). No
  emulator. Demo mode on and off, phone nearby and away, always-on.
- WR-6.3 Build and tests pass. BUILD_LOG entry; the watch is added to the README.

## Decisions (27 Nov)
- Watch face flicker: plays for a few seconds each time the screen turns on, then holds still
  (WR-4.3). The face cannot read the bad-night flag, so it flickers on every screen-on; the watch app
  keeps the phone's rule (steady after good sleep).
- Always-on shows only the glowing age (WR-4.4).
- Ghosts on the watch: later. For now the ghost count is text only.

## WR-9: The nine rooms on the watch (added 3 Dec)
- WR-9.1: Below the pumpkin page the watch app shows the nine rooms as a vertical list, one room per row, each row the full width of the screen. Order, names, values and years are the phone's room cards, already formatted by the phone (the watch computes nothing).
- WR-9.2: A row shows the room name, the state in words (On target, Watch it, Costing years) in its colour, the metric name, the value with its unit, and the years (or "Calibrating").
- WR-9.3: The summary carries the rooms as one optional text field. A phone app without it still works (no list). A malformed list rejects the whole summary. No raw health data and no history are sent.
- WR-9.4: The pumpkin stays the first page with its bob and age-only flicker; rooms never flicker. Scroll by touch or the crown. Tap on the pumpkin or a room opens the phone's Home. The Tile, complication and watch face do not change.
- WR-9.5: The same cache and the 2-day stale note apply.
