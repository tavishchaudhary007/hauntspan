# Hauntspan lab on Modal

The same lab as the Colab notebook (`lab-server/`), always on, on an L4 GPU. Spec: `.kiro/specs/modal-lab`.

## One-time setup (on your PC)

1. `pip install modal`
2. `modal token new` (opens the browser to sign in)
3. `modal secret create hauntspan-lab LAB_TOKEN=<a long random value>`
   (make one with `python -c "import secrets; print(secrets.token_urlsafe(32))"`; keep it, the Worker needs the same value)
4. `modal run lab_modal/app.py::download_weights` (about 10 to 20 min, once; fills the Volume `hauntspan-weights`)
5. `modal deploy lab_modal/app.py` and copy the URL it prints (ends in `.modal.run`)
6. Modal website > Settings > Usage and billing: set the workspace budget to **$30**.

## Cloudflare Worker

Paste the new `worker/ghost_doctor/worker.js` in the dashboard, then add two secrets (Worker > Settings > Variables and secrets):

- `MODAL_LAB_URL` = the URL from step 5
- `MODAL_LAB_TOKEN` = the same value as `LAB_TOKEN` in step 3

The phone never sees either. Limits in the Worker: 10 calls a day and one open session per device.

## Try it

Future Self screen > **Call (Modal)**. The call corner shows "Modal". The first call after 10 idle minutes pays a cold start
(container plus model load); opening the Future Self screen already pings `/warm` so the models load while you read.

## Logs and cost

`modal app logs hauntspan-lab` shows the lab's own lines (`[speak] ... timing {...}`, `[modal] models loaded in N s`).
GPU seconds per call: Modal dashboard > the app > the function's calls (or Usage). The container stops 2 min after the last request
(`scaledown_window=120`, user decision 4 Dec; was 600), and those 2 idle minutes are billed. When it stops, every session in it
is gone: the next call starts cold and reopens from the phone's cache.

## Notes

- `requirements.lock` is the Colab **lab environment's** set (`lab-server/requirements-lock.txt`, torch 2.6.0+cu124, Python 3.11).
  The file `colab-system-freeze.txt` is the `pip freeze` you made on Colab: that is Colab's own Python 3.13 (torch 2.14+cu130),
  which the lab does not use. To check the lab's real set on Colab: `!uv pip freeze --python /content/labenv/bin/python`.
- The Colab lab does not use mmcv, mmdet or mmpose (MuseTalk's face box comes from MediaPipe), so there is one image and one class.
- Memory snapshots are not turned on: the models load straight into GPU memory in `@modal.enter()`, which plain CPU snapshots do not
  keep. Turn on `enable_memory_snapshot` only after testing GPU snapshots.
- One container at most (`max_containers=1`): each session lives in that container's memory and `/tmp`, so a second container would
  not know it.
- Privacy: user photos, voices and clips stay in `/tmp/hauntspan` in the container and are wiped on `/session/close`, after 15 min idle
  and when the container stops. The Volume holds weights only.
