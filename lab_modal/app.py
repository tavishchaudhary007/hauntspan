"""Hauntspan lab on Modal (spec .kiro/specs/modal-lab).

The same lab as the Colab notebook: this file only builds the machine and starts lab-server/server.py's `create_app` with the real
models. The pipeline, the routes and the request and response shapes are the Colab server's own (lab-server/ is copied into the image
unchanged), so the phone code is shared.

    modal run lab_modal/app.py::download_weights     # once, about 10 to 20 min, into the Volume hauntspan-weights
    modal deploy lab_modal/app.py                    # prints the URL for the Worker secret MODAL_LAB_URL

Privacy: user photos, voices and clips live only in /tmp/hauntspan inside the container, are wiped on /session/close, after 15 min
idle (the lab's own SessionStore) and when the container stops. The Volume holds model weights only.
"""
from __future__ import annotations

import os
from pathlib import Path

import modal

APP_NAME = "hauntspan-lab"
ROOT = Path(__file__).resolve().parent.parent          # the repository
WEIGHTS = "/weights"                                     # the Volume
CODE = "/opt/hauntspan/lab-server"

# Model code at the same pinned commits as the notebook (step 2).
REPOS = {
    "SAM": ("https://github.com/yuval-alaluf/SAM.git", "c1895aef275e702fba7560284dc16df60d65210e"),
    "LivePortrait": ("https://github.com/KwaiVGI/LivePortrait.git", "9b294b3d0536135442ea73cb01e6cb3ca7029dd3"),
    "MuseTalk": ("https://github.com/TMElyralab/MuseTalk.git", "2536eaf06b85f775d8e04b7fd81bf6699155a58d"),
}

ENV = {
    # The notebook's settings (step 1 and step 5): Chatterbox voice, aged voice and generated idle life on, FADING off.
    "USE_FADING": "0", "AGE_VOICE": "1", "IDLE_LIFE": "1", "OPENVOICE_DIR": "/nonexistent",
    "LAB_WEIGHTS": f"{WEIGHTS}/lab", "LAB_TMP": "/tmp/hauntspan", "MPLBACKEND": "Agg", "PYTHONUNBUFFERED": "1",
    "SAM_DIR": "/opt/SAM", "LIVEPORTRAIT_DIR": "/opt/LivePortrait", "MUSETALK_DIR": "/opt/MuseTalk",
    # Hugging Face (Chatterbox, faster-whisper) and InsightFace caches point into the Volume: nothing is fetched in a request.
    "HF_HOME": f"{WEIGHTS}/hf", "HF_HUB_OFFLINE": "0", "INSIGHTFACE_HOME": f"{WEIGHTS}/insightface",
    "CUDA_HOME": "/usr/local/cuda", "TORCH_EXTENSIONS_DIR": f"{WEIGHTS}/torch_extensions",
}

image = (
    # CUDA 12.4 with nvcc (SAM compiles its StyleGAN ops with ninja at first use), Python 3.11 as in the notebook's lab environment.
    modal.Image.from_registry("nvidia/cuda:12.4.1-cudnn-devel-ubuntu22.04", add_python="3.11")
    .apt_install("ffmpeg", "libgl1", "libglib2.0-0", "git", "wget")
    .pip_install("uv")
    # The exact versions the Colab lab runs (lab-server/requirements-lock.txt, copied to requirements.lock), torch 2.6.0+cu124.
    .add_local_file(str(ROOT / "lab_modal" / "requirements.lock"), "/opt/requirements.lock", copy=True)
    .run_commands(
        "uv pip install --system -r /opt/requirements.lock --extra-index-url https://download.pytorch.org/whl/cu124 --index-strategy unsafe-best-match",
        "uv pip install --system faster-whisper==1.0.3",
    )
    .run_commands(*[f"git clone -q {url} /opt/{name} && git -C /opt/{name} checkout -q {sha}" for name, (url, sha) in REPOS.items()])
    # Weights the model repos expect inside their own folders: links into the Volume (empty until download_weights has run).
    .run_commands(
        f"rm -rf /opt/LivePortrait/pretrained_weights && ln -s {WEIGHTS}/liveportrait /opt/LivePortrait/pretrained_weights",
        f"rm -rf /opt/MuseTalk/models && ln -s {WEIGHTS}/musetalk /opt/MuseTalk/models",
        f"mkdir -p /root && ln -s {WEIGHTS}/insightface /root/.insightface",
    )
    .env(ENV)
    # The Colab server's modules, unchanged (last, so a code change does not rebuild the layers above).
    .add_local_dir(str(ROOT / "lab-server"), CODE, ignore=["tests", "__pycache__", "*.ipynb", "make_zip.py"])
)

app = modal.App(APP_NAME, image=image)
volume = modal.Volume.from_name("hauntspan-weights", create_if_missing=True)
secret = modal.Secret.from_name("hauntspan-lab")          # LAB_TOKEN, the same check as the Colab server's X-Lab-Token


@app.function(volumes={WEIGHTS: volume}, timeout=60 * 60, cpu=4, memory=16384)
def download_weights() -> None:
    """Once: every weight the lab needs, into the Volume (the notebook's step 4, plus the caches Chatterbox, faster-whisper and
    InsightFace fill on first use). Run again only to refresh; it skips files that are there."""
    import subprocess

    def sh(cmd: str) -> None:
        print("+", cmd, flush=True)
        subprocess.run(cmd, shell=True, check=True)

    lab, lp, mt = f"{WEIGHTS}/lab", f"{WEIGHTS}/liveportrait", f"{WEIGHTS}/musetalk"
    for d in (lab, lp, mt, f"{mt}/face-parse-bisent", f"{WEIGHTS}/hf", f"{WEIGHTS}/insightface"):
        os.makedirs(d, exist_ok=True)
    if not os.path.exists(f"{lab}/sam_ffhq_aging.pt"):
        sh(f'gdown -q "https://drive.google.com/uc?id=1XyumF6_fdAxFmxpFcmPf-q84LU_22EMC" -O {lab}/sam_ffhq_aging.pt')
    sh(f"wget -q -nc -O {lab}/face_landmarker.task https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task || true")
    sh(f"wget -q -nc -O {lab}/selfie_segmenter.tflite https://storage.googleapis.com/mediapipe-models/image_segmenter/selfie_segmenter/float16/latest/selfie_segmenter.tflite || true")
    sh(f'huggingface-cli download KlingTeam/LivePortrait --local-dir {lp} --exclude "*.git*" "README.md" "docs"')
    sh(f'huggingface-cli download TMElyralab/MuseTalk --local-dir {mt} --include "musetalkV15/musetalk.json" "musetalkV15/unet.pth"')
    sh(f'huggingface-cli download stabilityai/sd-vae-ft-mse --local-dir {mt}/sd-vae --include "config.json" "diffusion_pytorch_model.bin"')
    sh(f'huggingface-cli download openai/whisper-tiny --local-dir {mt}/whisper --include "config.json" "pytorch_model.bin" "preprocessor_config.json"')
    if not os.path.exists(f"{mt}/face-parse-bisent/79999_iter.pth"):
        sh(f'gdown -q "https://drive.google.com/uc?id=154JgKpzCPW82qINcVieuPH3fZ2e0P812" -O {mt}/face-parse-bisent/79999_iter.pth')
    sh(f"wget -q -nc -O {mt}/face-parse-bisent/resnet18-5c106cde.pth https://download.pytorch.org/models/resnet18-f37072fd.pth || true")
    # Caches the lab fills on first use: fetched now, so a request never downloads.
    from huggingface_hub import snapshot_download
    snapshot_download("ResembleAI/chatterbox")
    snapshot_download("Systran/faster-whisper-base.en")
    try:
        from insightface.app import FaceAnalysis      # the under-18 check's model (optional in the lab)
        FaceAnalysis(name="buffalo_l", root=f"{WEIGHTS}/insightface", providers=["CPUExecutionProvider"]).prepare(ctx_id=-1)
    except Exception as e:                           # noqa: BLE001 - insightface is not in the Colab lab either
        print("insightface not installed: the under-18 check falls back as on Colab:", type(e).__name__)
    volume.commit()
    sh(f"du -sh {WEIGHTS}/* || true")


@app.cls(
    gpu="L4",
    volumes={WEIGHTS: volume},
    secrets=[secret],
    scaledown_window=120,          # stays warm 2 min after the last request (user decision 4 Dec; was 600)
    min_containers=0,
    # One container: the lab keeps each session's face, voice and clips in that container's memory and /tmp, so a second
    # container would not know the session (a /speak landing there would 404). See the spec, MODAL-1.4.
    max_containers=1,
    timeout=60 * 30,
    cpu=8,
    memory=32768,
)
@modal.concurrent(max_inputs=16)   # status polls, clip downloads and one streaming /speak at the same time
class Lab:
    @modal.enter()
    def load(self) -> None:
        import shutil
        import sys
        import time

        t0 = time.time()
        sys.path.insert(0, CODE)
        os.chdir(CODE)
        from cache import SessionStore
        from models_real import RealModels
        import server

        root = Path(os.environ["LAB_TMP"])
        shutil.rmtree(root, ignore_errors=True)
        self.web = server.create_app(RealModels.load(), SessionStore(root), os.environ["LAB_TOKEN"])
        self.store_root = root
        self.loaded_s = round(time.time() - t0, 1)
        print(f"[modal] models loaded in {self.loaded_s} s", flush=True)

        # /warm (spec modal-lab MODAL-1.3): the phone's background ping. Reaching it means the container is up and the models are in.
        from fastapi import Depends, Header, HTTPException

        token = os.environ["LAB_TOKEN"]

        def auth(x_lab_token: str = Header(default="")) -> None:
            import hmac
            if not hmac.compare_digest(x_lab_token, token):
                raise HTTPException(status_code=401, detail="unauthorized")

        loaded = self.loaded_s

        @self.web.get("/warm", dependencies=[Depends(auth)])
        def warm() -> dict:
            return {"ready": True, "loaded_s": loaded}

    @modal.exit()
    def wipe(self) -> None:
        import shutil
        shutil.rmtree(self.store_root, ignore_errors=True)       # privacy: nothing of a user outlives the container

    @modal.asgi_app()
    def web_app(self):
        return self.web
