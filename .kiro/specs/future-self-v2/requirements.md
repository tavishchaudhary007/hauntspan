# Future Self v2: requirements

Replaces parts of `future-self-call` (timelines, wrinkle textures, call limits) and `future-self-realistic`
(timelines, compositing, motion, loading, call screen). Scope: the future-self feature, the lab server and
the Worker. Not touched: Home, Breakdown, About, the portrait, the watch app. No keys, `LAB_TOKEN` or
model weights in the repo.

## FSV2-1 One call session (bug fix)
1. One `CallController` (ViewModel-scoped) owns the call. States: Idle, Preparing, Connecting, Live, Ended.
   Fallback is a flag on Live (same session, same history), not a new state.
2. Only the controller opens or closes the Live session. `start()` does nothing unless the state is Idle,
   so calling it twice, rotating, or recomposing never makes a second session.
3. One greeting per call. One timer: the controller holds the start time.
4. Hang-up order: stop audio, release players, show the end card, then leave. No black frame.

## FSV2-2 Two futures, switch anytime (no Younger)
1. Remove the Younger timeline, its UI and code paths.
2. `futureAge = max(70, realAge + 20)`. `pace = equivalentAge / realAge`.
   `looksAge = futureAge * pace`, with `looksAge - futureAge` clamped to +-12.
3. If equivalent >= real: A = "Nothing changes" (current pace). B = "Fix <habit>": apply `best_next_step`
   through `what_if`, recompute the pace.
4. If equivalent < real (fit): A = "Keep this up". B = "Let <habit> slip": set the strongest habit to
   the population average through `what_if`, recompute.
5. Caption: "Age 70 · looks N · if today's pace holds", plus an info line (an illustration, not a diagnosis).
6. Pill "A <-> B" at the top; switching works at any time, also mid-sentence.
7. Both futures are fully prepared before the call (aged face, idle loop, voice settings).
8. Switch: 400 ms crossfade between two players; a speaking player's audio fades out over the same 400 ms.
9. One Live session for both selves. The system instruction describes both. A switch sends a context
   turn ("Now speaking: B, the you who fixed sleep"); the new self briefly acknowledges what was asked.
10. Same cloned voice. The declining self is about 8% slower and slightly lower; the healthy self normal.

## FSV2-3 Background matches the app
1. The lab no longer composites onto `future_self_room.png`; the asset leaves the call.
2. The lab outputs the person only as packed-alpha MP4: colour left half, alpha matte right half
   (MediaPipe selfie segmentation, 3 px feather).
3. The app draws the call over the AGSL light-ray backdrop plus the pumpkin glow, using a TextureView
   GLES shader that unpacks the alpha.
4. Grade per future: declining = cool green fog, slightly dimmer rays; healthy = warm candle tint with a
   gentle flicker. The tint crossfades with the switch.
5. Reduced motion or battery saver: a static backdrop frame.

## FSV2-4 Natural motion (lab)
1. LivePortrait is no longer driven by the 10 s calibration clip.
2. It is driven by footage recorded during the voice-script step, cut into 2-4 s segments, stitched in
   random order, no segment repeated within 30 s, crossfade at matched head poses.
3. Listening idle: blinks every 2-6 s, breathing, eyes on camera. Talking: head motion scales with speech
   energy; MuseTalk edits only the mouth region.
4. Declining self moves slower with damped amplitude (about 0.7x).

## FSV2-5 Loading
1. Stage 1 (Skip button): "The Reckoning", an animated skeleton at a desk (Compose Canvas, vectors only)
   working out real age, equivalent age, pace, age at 70, looks A, looks B.
2. Stage 2: calm loop (candle, embers, slow fog, hum about 6 breaths a minute) with honest progress lines
   from `GET /lab/status`: "Ageing your face... Learning your voice... Waking them up...".
3. Prepared futures are cached per photo and voice; later calls skip to a short loop.
4. Reduced motion: a static frame plus progress text.

## FSV2-6 Call screen
Name "You · 70" (Metal Mania, name only), caption subtitle (Special Elite), call timer, small draggable
self-view, bottom bar Mute, Captions, Switch, End. Candle-flicker edge vignette, bat-wing red End button.
No WhatsApp logo, name or green. Captions on by default.

## FSV2-7 End card
Both faces side by side with labels, "N years apart", one action from `best_next_step`
("In bed by 11 tonight. Remind me?" schedules a local notification). Close button.

## FSV2-8 Robustness and privacy
1. One future fails: show only the other (hide the pill, no error screen). Both fail: on-device fallback.
2. Call cap 3 minutes; gentle goodbye at 2:45.
3. Settings > Future Self > "Delete my future self": removes cached faces, videos, voice data on the
   phone and calls `DELETE /lab/data`.
4. Debug toggle "Demo mode": plays a bundled pre-rendered call from local files.
5. Refuse when the lab's age estimate says under 18. Never de-age.

## FSV2-9 On-device fallback: wrinkle placement
1. Replace the static textures (`age_wrinkles.png`, `age_spots.png`, `age_sag_shading.png`) with
   procedural creases anchored to MediaPipe landmarks, recomputed every frame: nasolabial folds,
   marionette lines, crow's feet, forehead lines.
2. A feathered exclusion mask from the outer-lip, eye and nostril loops multiplies every aging effect.
3. Strength scales with `looksAge`; soft multiply shading with a highlight edge, no dark lines.
4. Same two-future story, pill, crossfade and backdrop as the lab call.
5. Test: no aging pixel inside the lip polygon, for open and closed mouth landmark sets.

## FSV2-10 Tests and previews
Unit: age maths, CallController states, switch during speech, `/status` parsing, packed-alpha math.
Lab: packed-alpha size, segment scheduler. Previews: loading stages, call in both futures, end card,
reduced motion.

## FSV2-11 Pumpkin in the call background (added)
1. Reuse the Home pumpkin: the same baked layers from `StageCompositor.build` (body, body_glow, carved digits). Home is not changed; no art is duplicated.
2. Layers, back to front: AGSL light-ray backdrop, pumpkin, the person (packed-alpha video), call UI.
3. Placement: behind the person's shoulder, on the side with more empty room, about 35% of screen height, lifted onto an implied shelf, soft blur (depth of field). Its glow lights the backdrop.
4. Placement is computed from the person's alpha bounding box and never overlaps the face box. If the person fills the frame, the pumpkin drops into the lower corner.
5. The carved number is that future's looksAge (same value as the caption).
6. Declining or "let it slip": rot (desaturation, darker edges, vertical squash about 4%, weaker irregular flicker, faint green fog at the base). Healthy: fresh orange, warm steady glow.
7. On a switch the pumpkin blends between states inside the 400 ms crossfade. The number flickers out and relights with the new age (about 600 ms in total, ending after the face crossfade).
8. End card: a small pumpkin under each face with its looksAge.
9. Also shown in the on-device fallback.
10. Reduced motion or battery saver: static pumpkin, instant number swap, no flicker.
11. Tests: placement never overlaps the face box (centred, left, right, full frame); number equals looksAge for A and B; state blend at 0, 0.5, 1. Previews: both futures and the mid-switch frame.
