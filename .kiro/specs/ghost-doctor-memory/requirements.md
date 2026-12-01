# Ghost Doctor Memory: requirements

v1, 1 Dec 2026. The chat is saved on the phone. The Ghost Doctor remembers what he advised, without
re-sending the whole history to Gemini. Builds on `.kiro/specs/ghost-doctor-tools` (tools, 5 calls per message).

Unchanged: Home, Breakdown, About, the portrait, the watch app. No keys in the repo. Worker: ideally no
change (the summary call reuses the existing text route).

## GDM-1 Storage (Room, local only, never synced)
- GDM-1.1 `Visit(id, startedAt, endedAt, summary)` and `Message(id, visitId, role, text, toolCalls, createdAt)`.
- GDM-1.2 A new visit starts on a new local day, or after 4 h idle.
- GDM-1.3 The chat shows the full history grouped by visit. Date headers in Special Elite:
  "Consultation · 1 Dec 2026". Older visits load lazily (a page of visits at a time).

## GDM-2 Context sent to Gemini
- GDM-2.1 Each request sends: the system prompt, the current visit's last 20 messages, and a
  `DoctorMemory` block of at most about 600 tokens (estimate: 4 characters a token, cap 2400 characters).
- GDM-2.2 DoctorMemory holds: the last 3 visit summaries; open prescriptions (habit, target, date given,
  adherence); the user's stated goals and constraints.
- GDM-2.3 Older raw messages are never sent.
- GDM-2.4 Trimming order when over the cap: goals last, then oldest summary first, then extra prescriptions.

## GDM-3 Summaries and prescriptions
- GDM-3.1 When a visit ends (or at the next app open), one Gemini text call through the existing Worker
  returns JSON: `{ summary (max 60 words), prescriptions: [{habit, target, metric, givenAt}], goals: [] }`.
- GDM-3.2 The JSON is validated. On failure or offline, the summary is the last 5 user and doctor lines,
  and the call is retried later.
- GDM-3.3 Prescription: id, habit, target, metric, givenAt, status (active, kept, broken, retired).
  At most 3 active. A new one on the same habit retires the old one.

## GDM-4 Follow-ups
- GDM-4.1 On the first message of a new visit, each active prescription older than 2 days is scored with
  `get_habit_history`: days (or nights) met out of the days since given.
- GDM-4.2 Scores go into DoctorMemory. The doctor opens with a check-in ("I told you bed by 11. You managed
  4 of 7 nights."). Praise first at 70% or more; otherwise a mischievous nudge, never shaming.
- GDM-4.3 kept after 5 of 7 days. broken after 7 days below 40%. Kept ones show a small "cured" stamp.
- GDM-4.4 The limit of 5 tool calls per message still holds. Scoring runs in the app, not as model calls.

## GDM-5 Controls
- GDM-5.1 Top bar: "New consultation" starts a fresh visit. Memory is kept.
- GDM-5.2 Menu: "Burn the records", with a confirm dialog. It deletes all visits, messages, summaries and
  prescriptions. A short burning-paper animation (static under reduced motion).
- GDM-5.3 Settings toggle "Doctor remembers me", default on. Off: nothing is sent beyond the current visit.
- GDM-5.4 Small text under the input on first use: "Chats stay on this phone. Short notes go to Gemini to
  answer you."

## GDM-6 Tests and previews
- Unit: visit boundary (new day, 4 h idle); DoctorMemory size cap; summary JSON parse and fallback;
  prescription lifecycle (replace, kept, broken); adherence scoring; memory off sends no memory;
  burn deletes everything.
- Previews: history with two visits, check-in message, cured stamp, burn dialog.
