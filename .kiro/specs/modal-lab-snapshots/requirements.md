# Modal cold start: memory snapshots (plan only, 4 Dec)

User request 4 Dec: investigate as a separate task and show the plan before building. Idle window stays 10 min for now.

## Requirements
- MS-1 Measure the cold start in parts before changing anything: container start (Modal's own start time), model loading from the
  Volume, CUDA initialisation, and the warm-up line. Log one line each in `@modal.enter()`.
- MS-2 Check compatibility: the Modal SDK version in `lab_modal/app.py`, CPU memory snapshots (`enable_memory_snapshot=True` with
  `@modal.enter(snap=True)` for the CPU part and `snap=False` for moving to the GPU), and the newer GPU memory snapshot option, against
  torch 2.6.0+cu124, SAM, Chatterbox, LivePortrait, MuseTalk (and faster-whisper, InsightFace).
- MS-3 A snapshot is taken only from a freshly started container before any request: models only. Never a face, voice
  conditioning, health data, avatar feature, matte or session. The session store starts empty after a restore.
- MS-4 Ordinary model loading stays as the fallback (a failed or missing snapshot loads as today).
- MS-5 No GPU, CPU or RAM change; `max_containers=1`, `min_containers=0`, scale-down unchanged.
- MS-6 Compare: startup latency, snapshot storage, and total Modal cost per visit, measured, against today.
- MS-7 Then compare idle windows of 1, 2, 5 and 10 min with the measured cold start, the regeneration cost after a scale-down
  (spec lab-call-startup-latency) and the user's waiting time.

## Plan
1. Timing lines in `Lab.load()` (container up, each model loaded, CUDA ready, warm-up done). Deploy, 3 cold starts. Measured table.
2. Read the Modal SDK docs for the installed version; list which models can be loaded on CPU in the snapshot phase and moved to
   the GPU after the restore.
3. A flagged variant (`LAB_SNAPSHOT=1`) of `Lab.load()` split into a snap phase (CPU) and a restore phase (GPU). Tested by deploying
   to a second app name so the live app is untouched.
4. 3 cold starts with the snapshot; compare; the user decides.
