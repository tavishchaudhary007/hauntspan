# Ghost Doctor Q&A Chat — Requirements

> Source: SPEC.pdf Section 8.4 (Ghost doctor rules) plus the Q&A feature request. Section 8 overrides earlier sections.
> Scope: one new feature. No change to the age model, metrics, weekly narration or other screens.

## AC-1 Screen and entry

- [ ] A chat screen titled "Ask the Ghost Doctor" exists, in the same dark haunted style.
- [ ] It opens from a button on the House screen. It is not in the bottom bar.
- [ ] Four suggested question chips are shown: "Why did my age go up?", "What should I fix first?", "Why are there ghosts this week?", "Which room is my strongest?".
- [ ] A free-text box accepts a question. Tapping a chip sends that question.

## AC-2 Request content (privacy)

- [ ] Each question goes to the existing Lambda proxy (same URL) with `action: "chat"`.
- [ ] The body holds only: `action`, `question`, `history` (last few messages), `summary`.
- [ ] `summary` is the same computed JSON as the weekly narration: age, range, pace, perMetricYears, notableEvents.
- [ ] No raw health data (series, heart-rate samples, sleep stages) is ever sent.
- [ ] The Lambda also drops any field outside the summary whitelist.

## AC-3 Lambda

- [ ] The chat is a new `action` on the existing function (`index.handler`). No new function.
- [ ] The Gemini API key stays in the Lambda environment only. Model: `gemini-3.5-flash`.
- [ ] The system prompt says: answer only from summary numbers and spec metric notes; never invent numbers; say so plainly if the data cannot answer; never diagnose and point to a doctor for medical-sounding questions; ghost voice with short, practical answers (a few sentences).

## AC-4 Behaviour

- [ ] A typing indicator shows while waiting.
- [ ] On error or offline, a short template reply is shown (computed numbers only).
- [ ] While calibrating (under 21 days), the reply says there is not enough data. No network call.
- [ ] Question length is limited. A simple rate limit protects the free Gemini tier.
- [ ] Limits live in `Evidence.kt` labeled "design choice". No magic numbers elsewhere in the app.
- [ ] Demo mode works with the bundled sample summary (via the existing repository switch).

## AC-5 Tests

- [ ] A unit test proves the request holds only the summary JSON and no raw data.
- [ ] Unit tests cover question/history limits, template fallback and the rate limiter.
