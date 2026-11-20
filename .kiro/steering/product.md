# Product Steering — Watch Age

## Goal
Build an Android app that reads Galaxy Watch health data via Samsung Health, computes a biological "real age" from nine WHOOP-derived metrics, and presents the result as an animated haunted house with an LLM ghost-doctor narrator.

## Context: Kiroween 2026 — Frankenstein Category
This app is a Kiroween 2026 contest entry in the Frankenstein category. The theme is a haunted house where each room represents one health metric. A ghost doctor (powered by Gemini via AWS Lambda) narrates the user's biological age in a creepy, theatrical tone.

## Target Audience
- Galaxy Watch owners who want a fun, spooky way to understand their health data
- Health-conscious users who understand concepts like VO2max, sleep consistency, and HR zones
- Contest judges evaluating creativity, technical depth, and Kiroween theming

## Core Value Proposition
Turn dry health numbers into a dramatic haunted-house experience: "Your biological age is 34, but you're aging at 1.3 years per year — the Ghost Doctor has thoughts."

## Key User Journeys
1. **First launch**: Grant Samsung Health permissions → see Probe screen with raw data → understand the app works
2. **Main experience**: View haunted house → tap a room → see per-metric breakdown → hear ghost doctor narration
3. **Trends**: Check weekly age over time on the Trends screen
4. **Demo mode**: Try the app without a Galaxy Watch using bundled synthetic data

## Non-Goals
- No Apple Health, Fitbit, or Garmin support
- No social sharing or leaderboards
- No paid tier or subscriptions
- No emulator support (real device only)

## Success Criteria
- App installs and runs on a real Android device with a paired Galaxy Watch
- All nine metrics compute correctly from real Samsung Health data
- Ghost Doctor returns a response within 5 seconds
- Haunted house animation is smooth (60 fps on mid-range hardware)
- Demo mode works without any Samsung Health data
