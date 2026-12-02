# Bug: lab call stuck on the filler, tasks

- [x] 1. Trace the code path and write the diagnosis (requirements.md); check Gemini via the Worker live
- [x] 2. Colab: stage marks with times, tracebacks, {stage, error} per sentence, test
- [x] 3. App: LabLog (tag LabCall, ring of 20, masking)
- [x] 4. Echo guard on the lab mic (root cause)
- [x] 5. /speak deadlines 90 s / 60 s, HTTP and stage errors
- [x] 6. Recovery: retry once, 404 re-setup from the saved recording, then on-device with the same question and the note
- [x] 7. Filler at most twice; empty script error state
- [x] 8. Debug panel with Test lab
- [x] 9. Unit tests, BUILD_LOG, build, zip
- [ ] 10. On the phone: one question with Logcat `adb logcat -s LabCall`, and the Colab log
