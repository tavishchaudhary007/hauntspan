# Hauntspan for Wear OS: design

```
phone                                              watch (:wear)
HouseViewModel state changes                       WearableListenerService
  -> WatchSync (new, phone)                          -> SummaryStore (DataStore + 2 PNG files)
     builds Summary + composites pumpkin PNGs           -> app screen (Compose for Wear OS)
     DataClient.putDataItem(/hauntspan/summary)         -> Tile (ProtoLayout)
                                                        -> complication data source
                                                             SHORT_TEXT / SMALL_IMAGE / PHOTO_IMAGE
                                                        -> watch face (WFF XML, reads our complication)
```

## Phone side (the only phone change)
- `WatchSync`: called after the age or night signals update. It uses the existing
  `StageCompositor` output for the current age (no change to it): pumpkin + digit crops + pumpkin
  glow at full level, cropped to the pumpkin's circle, scaled to 454 px, black outside. The ambient
  image is the glowing age alone: the inner glow inside the digit masks, on black.
- `Summary` codec in a tiny shared Kotlin file used by both modules (pure Kotlin, unit tested).
- Sends only when something changed (hash of the summary), with `setUrgent()`.

## Watch side
- `SummaryStore`: last summary in DataStore, images as files; `isStale()` = older than 2 days.
- App: one screen. Pumpkin image with a `graphicsLayer` bob and a brightness filter driven by a
  copy of the phone's flicker rule (same constants, so it behaves the same; capped at 3 flashes a
  second). Text below. Tap: `RemoteActivityHelper.startRemoteActivity` with the phone's Home intent.
- Tile: ProtoLayout with the small pumpkin as an image resource (versioned by updated-at), age,
  range, ghost count. Click: launch the watch app.
- Complication data source: SHORT_TEXT age; SMALL_IMAGE pumpkin with ambient outline;
  PHOTO_IMAGE full pumpkin. `ComplicationDataSourceUpdateRequester` when new data arrives.
- Watch face: a code-free `:watchface` module (`hasCode=false`, WFF XML in `res/raw/watchface.xml`).
  Layers, bottom to top: black; a full-screen PHOTO_IMAGE complication slot (our data source: the
  pumpkin) shown only in active mode; a full-screen SMALL_IMAGE slot (our data source: the glowing
  age alone) shown only in ambient; a flicker overlay (animated WebP of a dark radial layer whose
  opacity flickers for 3 s, then clear), `play="ON_VISIBLE"`, hidden after playing and in ambient;
  thin hour and minute hands (`AnalogClock`), active only.
- The phone sends three images: the pumpkin (active face, app, Tile), the glowing age on black
  (ambient face), and nothing else.
