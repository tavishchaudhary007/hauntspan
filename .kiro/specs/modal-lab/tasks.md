# Tasks: modal-lab

- [x] 1. `lab_modal/app.py` (image, Volume, secret, `download_weights`, `Lab` class with `@modal.enter`, `/warm`, wipe on exit), `requirements.lock`, README.
- [x] 2. Worker `/lab-modal/*` (shared proxy with `/lab`), `/warm`, per-device limits, 300 s first byte; tests.
- [x] 3. App: `LabClient(prefix, deviceId)`, `LabEndpoint`, `ModalWarmGate`, `LabController.useLab/warmModal`, "Call (Modal)" button, "Modal" tag, fallback note; tests.
- [ ] 4. User: download weights, deploy, Worker secrets, paste worker.js; then measure cold start, warm first sentence and GPU seconds per call (BUILD_LOG).
