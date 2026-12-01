# Ghost Doctor Memory: design

## Layers
- `core/memory/` (pure Kotlin, in `shared/src` style, unit-tested): `VisitPolicy`, `DoctorMemoryBuilder`,
  `SummaryParser`, `PrescriptionRules`, `Adherence`.
- `data/chat/` (Room): `VisitEntity`, `MessageEntity`, `PrescriptionEntity`, `ChatDao`. Database version 3 -> 4,
  auto-migration (new tables only). Schema exported.
- `ui/chat/`: `GhostChatViewModel` loads history, runs the follow-up, calls the summary on visit end.

## Flow of one message
1. `VisitPolicy.shouldStartNew(lastMessageAt, now, zone)`: new local day, or idle of 4 h or more.
2. First message of a visit: score each active prescription older than 2 days (`Adherence.score`), update
   statuses (`PrescriptionRules.review`).
3. Build `DoctorMemory` (if the toggle is on): last 3 summaries, active prescriptions with scores, goals.
   Cap 2400 characters. Rendered as a plain text block added to the system prompt.
4. Send: system prompt + memory block + last 20 messages of the current visit + the question.
5. Save the user and doctor messages with tool-call names.

## Summary
`SummaryParser.parse(json)` accepts only the three keys, trims the summary to 60 words, keeps at most 3
prescriptions with non-blank habit and target. Anything else gives `null`, and the fallback is
`SummaryParser.fallback(lastLines)`. A visit with `summary == null` after the end is retried on the next app open.

## Prescriptions
`PrescriptionRules.add(existing, new)`: retire an active one with the same habit, then keep at most 3
active (the oldest is retired). `review(p, metDays, daysSince)`: kept if metDays >= 5 within 7 days;
broken if daysSince >= 7 and met/daysSince < 0.4; else unchanged.

## Privacy
Only the memory block and the last 20 messages leave the phone. Burn deletes all four tables in one
transaction. The memory toggle lives in DataStore (`DOCTOR_REMEMBERS_KEY`).

## Worker
No change. The summary call uses the existing chat text route with a summarising system prompt.
