# Third-party notices

## Lab server models (spec future-self-realistic)

Checked on 30 Nov 2026 from each project's GitHub repository (licence field and LICENSE file). Weights
are downloaded by `lab-server/lab_server.ipynb` at run time in the user's own Colab, never committed and
never shipped in the app. The lab is for the user's own, non-commercial use.

| Part | Project (pinned commit) | Code licence | Weights and parts | Use here |
|---|---|---|---|---|
| Aging (default) | yuval-alaluf/SAM @ c1895ae | MIT | `sam_ffhq_aging.pt` trained on FFHQ (images CC BY-NC-SA 4.0); StyleGAN2 CUDA ops under the NVIDIA Source Code License (non-commercial) | On |
| Aging (opt-in) | MunchkinChen/FADING @ 14fefbf | **No licence file** (all rights reserved by default) | Specialised Stable Diffusion v1.4 weights (CreativeML OpenRAIL-M) on Google Drive | Off unless the user sets `USE_FADING = True` |
| Face points (aging alignment, MuseTalk face box) | MediaPipe Face Landmarker | Apache 2.0 | Apache 2.0 (replaces dlib and DWPose) | On |
| Voice | resemble-ai/chatterbox 0.1.7 | MIT | Model weights MIT; outputs carry Resemble's Perth watermark | On |
| Voice (fallback) | myshell-ai/OpenVoice v2 @ 74a1d14 | MIT | OpenVoiceV2 checkpoints MIT; MeloTTS MIT | Fallback |
| Head motion | KwaiVGI/LivePortrait @ 9b294b3 | MIT | InsightFace detection models: non-commercial research only (stated in LivePortrait's LICENSE) | On |
| Lip sync | TMElyralab/MuseTalk @ 2536eaf | MIT | musetalkV15 (MIT); sd-vae-ft-mse (CreativeML OpenRAIL-M); whisper-tiny (MIT); DWPose (Apache 2.0); face-parse-bisent (MIT) | On |
| Person cutout | google-ai-edge/mediapipe 0.10.21, selfie segmenter | Apache 2.0 | Apache 2.0 | On |
| Tunnel | cloudflare/cloudflared | Apache 2.0 | n/a | On |

Consequences:
- Because SAM's StyleGAN ops and LivePortrait's InsightFace models are
  non-commercial, the realistic call must not be offered commercially without replacing them.
- FADING has no licence, so Hauntspan does not enable it; a user who turns it on does so on their own
  responsibility.

## App (unchanged)

MediaPipe canonical face mesh and models: see `third_party/mediapipe/LICENSE`. Fonts: see
`third_party/fonts/`.
