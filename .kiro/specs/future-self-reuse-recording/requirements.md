# Future Self: reuse the recording

Today the phone deletes the consent line, the script video and the photo once the lab finishes a setup. When the lab
forgets the session (a new Colab run, or its 2 h wipe), the user has to give consent and record everything again.

## RU-1 Save once

- RU-1.1 After a complete take (consent line, script video and photo), the files stay on the phone in app-private
  storage, not the cache: `noBackupFilesDir/future_self_lab/setup` (the folder the flow already records into). This is
  app-private like `filesDir` but kept out of Android's cloud backup (the app has `allowBackup="true"`), so a face and
  voice never leave the phone that way.
- RU-1.2 A consent record `consent.json` is written next to them when the take is complete: consent_version, the name
  read in the consent line, the line itself, the time, and the SHA-256 of the consent recording.

## RU-2 Reuse

- RU-2.1 When the user starts setup ("Make it real (lab)") or a call while the lab is awake but holds no session for
  this phone, and a valid saved recording exists, the consent and recording screens are skipped: the saved files are
  uploaded and the flow goes straight to generating (the brewing screen).
- RU-2.2 Valid means: every file present and readable, each above the size the flow already demands (consent line at
  least 3 s, script video over 200 KB, photo present), `consent.json` readable, its consent_version equal to the app's
  `CONSENT_VERSION`, and the consent recording's SHA-256 matching the record.

## RU-3 Ask again only when

- RU-3.1 The user taps "Delete my face and voice" (deletes the recording and the record).
- RU-3.2 The user taps the small "Record again" option on the call start screen (the reveal). It drops the consent
  record at once and opens the consent screen; the new take replaces the old files.
- RU-3.3 The saved files are missing or unreadable, or the hash does not match.
- RU-3.4 `CONSENT_VERSION` changes.

## RU-4 Safety unchanged

- RU-4.1 Every upload still goes through the lab's under-18 check. A refusal shows the same message, and the saved
  recording and record are deleted, so a refused face is never kept or reused.
- RU-4.2 No other screen changes. "Record again" shows only on the reveal, only when a valid recording exists.

## RU-5 Tests

- A saved recording skips the screens; delete forces a re-record; Record again forces a re-record; a missing file forces
  a re-record (plus a changed consent_version and a damaged consent file).
