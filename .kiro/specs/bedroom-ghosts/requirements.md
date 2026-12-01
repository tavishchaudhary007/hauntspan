# Bedroom Ghosts: requirements

v1, 30 Nov 2026. Point the camera at your bed and see a ghost rise from it for each night your heart
rate spiked in the last 14 days.

Unchanged: Home, Breakdown, About, the portrait, the monster, the age maths and the watch app. On
Trends only a "Haunt my bedroom" button is added, near the Heartbeat Requiem card. Camera frames are
never saved or sent. No network code in this feature.

## BG-1 Data
- BG-1.1 Reuse `NightSpikeDetector.scanNights` (spec heartbeat-requiem, 14 nights). Each spike night
  gives its date, its biggest spike's time, peak bpm, baseline, duration and severity.
- BG-1.2 At most 7 ghosts, the most severe first.

## BG-2 Entry
- BG-2.1 A "Haunt my bedroom" button with a small ghost icon on Trends, near the Requiem card.
- BG-2.2 ARCore availability is checked with `ArCoreApk`. AR is optional in the manifest
  (`com.google.ar.core` meta-data "optional"; camera.ar uses-feature not required), so the app
  installs on phones without it.

## BG-3 AR scene (SceneView `arsceneview`, Compose)
- BG-3.1 Back camera, horizontal plane detection, light estimation on.
- BG-3.2 Coach text in LabNotes: "Move your phone slowly over your bed." Once a plane is found:
  "Tap your bed."
- BG-3.3 A tap makes an anchor at the hit point. Ghosts are camera-facing image billboards from
  `ghost_spike.png`, spread along a 1 m line around the anchor.
- BG-3.4 Each ghost rises out of the bed over 1.5 s, 300 ms apart, then bobs about 3 cm over 3 to 4 s
  and drifts slightly.
- BG-3.5 Size and glow follow severity: mild ghosts small and faint cyan, severe ones larger and tinted
  red. Opacity about 75 percent.
- BG-3.6 Tapping a ghost opens a card: date, time of the spike, peak bpm against that night's baseline,
  duration, a mischievous line, and a button that plays that night's Requiem.
- BG-3.7 Line example: "Tuesday's ghost: your heart hit 112 at 3:12 am. Late coffee, perhaps?"
- BG-3.8 Zero spike nights: one tiny friendly ghost waves and says "Nothing haunted your bed for 14
  nights. Rest easy."
- BG-3.9 The AR session pauses when the screen leaves and is released fully on exit.

## BG-4 Fallback (no ARCore, AR not installed, or camera denied)
- BG-4.1 A 2D scene in Compose: a dark room, a bed silhouette, the same ghosts rising from it, the same
  tap cards. It says why: "This phone can't do AR, so the ghosts came to you instead."

## BG-5 Errors
- BG-5.1 Too dark: "Even ghosts need some light. Turn a lamp on."
- BG-5.2 No surface after 15 s: "The bed is hiding. Try a well-lit spot with a patterned blanket."
- BG-5.3 Tracking lost: "The ghosts lost you. Hold still for a moment."

## BG-6 Privacy, performance, accessibility
- BG-6.1 Frames are never saved or sent.
- BG-6.2 30 fps or better on a mid-range phone; at most 7 billboards.
- BG-6.3 Reduced motion or battery saver: ghosts appear in place, no rising or bobbing.
- BG-6.4 TalkBack reads the ghosts as a list ("Ghost 1 of 3: 24 November, peak 112 bpm at 3:12 am"),
  with an accessible list view as an alternative to tapping in AR.

## BG-7 Tests
- BG-7.1 Unit tests: ghost count, order and scaling; the 7 cap; the zero-spike state; fallback choice.
- BG-7.2 Previews: the flat scene with 0, 3 and 7 ghosts, and the ghost card.
