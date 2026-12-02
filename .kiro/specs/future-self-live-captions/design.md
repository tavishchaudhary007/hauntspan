# Design

- `futureself/LiveCaptions.kt` (pure): `CaptionWord`; `WordTimings` (tokens, fromRanges, estimate with syllables,
  pauses and envelope snapping, parseCaptionsJson, align by letter edit distance with dynamic programming);
  `CaptionTrack` (sorted words, run starts at sentence ends and pauses over 1.2 s, binary search, a window with the
  2 s hold and fade); `CaptionLines` (greedy line breaking, last two lines, roll-up and pop progress).
- `ui/futureself/LiveCaptionView.kt`: one Canvas; a frame clock invalidates the draw only; each word is measured
  once with a TextMeasurer and cached by text; boxes and words are drawn per line; clipped to the fixed two-line
  area. A live region announces the finished sentence.
- Clocks:
  - Gemini Live (on-device call): the call's PcmPlayer counts enqueued frames and reports its AudioTrack play head.
    Each transcript chunk's words are estimated across the audio that arrived since the last chunk, on that clock.
    A barge-in flush clears the track and resets the clock.
  - Offline voice (TTS): onBeginSynthesis gives the rate, onRangeStart the frame of each range; the line's own
    PcmPlayer is the clock.
  - Lab call: each clip file has a `.captions.json` sidecar (script + Whisper words). When the ExoPlayer moves to
    a clip, its words load (aligned, or estimated over the clip's duration) and the clip position is the clock.
    Prerendered chip clips get a sidecar with their script. The demo copies the whole cache folder, sidecars too.
  - Lab server: `captions.py` runs faster-whisper (base.en, GPU then CPU) on the TTS wav; `/speak` adds `words` to
    each NDJSON line and saves `<clip>.captions.json`. Without faster-whisper the list is empty and the app estimates.
- Limit: the lab clips are video, so their estimate has no envelope snapping (no PCM on the phone).
