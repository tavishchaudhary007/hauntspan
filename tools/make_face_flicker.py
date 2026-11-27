"""Flicker frames for the watch face that dim only the glowing age, not the whole pumpkin.

Each frame is a dark layer shaped like the age's glow (taken from ambient_age.png, the glowing age
alone), at one of six strengths. The face plays them for ~3 s each time the screen turns on.
Run after the age images change (tools/update_watchface_age.ps1 does it).

    python tools/make_face_flicker.py
"""
import os

import numpy as np
from PIL import Image, ImageFilter

RES = os.path.join(os.path.dirname(__file__), "..", "watchface", "src", "main", "res", "drawable-nodpi")
SIZE = 450
STRENGTHS = [0.0, 0.1, 0.18, 0.25, 0.32, 0.4]    # flicker_0 (none) .. flicker_5 (deepest dip; was 0.88)

glow = Image.open(os.path.join(RES, "ambient_age.png")).convert("L").resize((SIZE, SIZE), Image.LANCZOS)
# Grow and soften the glow's shape a little, so its whole halo dims, not just the bright core.
shape = glow.filter(ImageFilter.MaxFilter(5)).filter(ImageFilter.GaussianBlur(3))
m = np.asarray(shape, dtype=np.float64)
m = np.clip(m / max(1.0, np.percentile(m[m > 0], 95) if (m > 0).any() else 1.0), 0.0, 1.0)

for i, s in enumerate(STRENGTHS):
    alpha = (m * s * 255).round().astype(np.uint8)
    rgba = np.zeros((SIZE, SIZE, 4), dtype=np.uint8)
    rgba[..., 3] = alpha
    Image.fromarray(rgba, "RGBA").save(os.path.join(RES, "flicker_%d.png" % i), optimize=True)
print("flicker frames written")
