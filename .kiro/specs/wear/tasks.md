# Hauntspan for Wear OS: tasks

| # | Task | Status |
|---|------|--------|
| 1 | Spec (this folder) and plan approved; answers to Q1 (face flicker) and Q2 (ghost art) | done |
| 2 | `:wear` module: Gradle, same applicationId and signing, Compose for Wear OS | done |
| 3 | Shared `Summary` codec + unit tests | done |
| 4 | Phone `WatchSync`: summary + pumpkin and ambient images, DataClient put on change | done |
| 5 | Watch `WearableListenerService` + `SummaryStore` (cache, 2-day staleness) + tests | done |
| 6 | Watch app screen: pumpkin, bob, flicker (max 3 flashes a second), text, tap to phone | done |
| 7 | Tile | done |
| 8 | Complication data source: SHORT_TEXT, SMALL_IMAGE, PHOTO_IMAGE | done |
| 9 | WFF watch face: time, pumpkin slot, ambient outline | done |
| 10 | Build, unit tests, BUILD_LOG, README | done |
| 11 | Real watch over wireless ADB: demo on/off, phone near/away, always-on (needs the user) | open |

- [x] WR-9. The nine rooms on the watch: `WatchRoom` and the optional `rooms` field in the shared summary, `WatchRooms.build` on the phone, `HouseViewModel.syncWatch`, `SummaryStore`, a scrolling `LazyColumn` with full-width `RoomRow`s in `MainActivity`, tests in `WatchTest`.
