# Future Self live word captions

Only the Future Self call captions and the code that produces word timings change.

## LC-1 Word timings: CaptionWord(text, startMs, endMs)
1. Phone voice (TextToSpeech): onRangeStart gives each range's audio frame; ranges map to the script's words.
2. Lab call: after the voice is made, faster-whisper (word_timestamps=True) runs on the final audio and the words go
   out with each clip (and into captions.json next to it). The app aligns them to the script, so names keep the
   script's spelling.
3. Demo call: the clips' captions files are copied with the clips.
4. No timings: per-word estimate from syllables over the clip, pauses of 150 ms at commas and 300 ms at full
   stops, starts snapped to silence gaps in the audio envelope when the audio is on the phone.
5. Times are read from the playback position of the audio that speaks them, never wall time.

## LC-2 Display
1. Each word appears at its start with an 80 ms fade. No karaoke highlight.
2. Two lines at most; when a third starts the top line slides up and out in 150 ms.
3. A sentence end or a pause over 1.2 s starts a fresh line.
4. Captions fade out 2 s after speech stops.
5. White system sans 16 sp (follows font scale) on black at 60%, a box hugging each line, 4 dp corners.
6. Bottom centre above the call controls, in a fixed two-line height. The CC toggle stays. Reduced motion: no fade
   or slide.
7. TalkBack reads the whole sentence once when it ends.

## LC-3 Performance
The position is read once per frame in the draw phase; the word list is binary searched; words are measured once.

## LC-4 Tests and previews
Range mapping, captions.json parsing and alignment, the estimate filling the clip, line breaking and roll-up, seek and
pause. Previews: first word, two lines, roll-up, long word, large font, reduced motion.
