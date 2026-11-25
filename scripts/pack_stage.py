"""
Pack the baked stage layers for the app.

    python scripts/pack_stage.py [--raw build/stage/raw] [--out app/src/main/assets/stage]

There is one lamp, so no overlap correction is needed. Steps:
1. Exact black. Channels at or below BLACK_THRESHOLD (out of 255) become 0, only where all three
   channels are that dark. Nothing is done at runtime, so faint haze and soft shadow edges survive.
2. WebP, lossless (lossy WebP turns exact black into near-black after decode). The black check is reported.
3. layout.json is copied, with the list of files.

Also writes build/stage/final_<age>.png: the app's blend at full light, for checking.
"""
import argparse
import json
import os

import numpy as np
from PIL import Image

BLACK_THRESHOLD = 2
WEBP_METHOD = 6


def load(path):
    return np.asarray(Image.open(path).convert("RGB"), dtype=np.float64) / 255.0


def to_u8(img):
    out = np.clip(np.round(img * 255.0), 0, 255).astype(np.uint8)
    dark = (out <= BLACK_THRESHOLD).all(axis=2)
    out[dark] = 0
    return out


def save_webp(arr, path):
    Image.fromarray(arr).save(path, "WEBP", lossless=True, method=WEBP_METHOD)
    return os.path.getsize(path)


def black_kept(arr, path):
    """Share of exact-black pixels that are still exact black after WebP decode."""
    zero = (arr == 0).all(axis=2)
    if not zero.any():
        return 1.0
    back = np.asarray(Image.open(path).convert("RGB"))
    return float((back[zero] == 0).all(axis=1).mean())


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--raw", default="build/stage/raw")
    p.add_argument("--out", default="app/src/main/assets/stage")
    p.add_argument("--preview-age", default="22")
    a = p.parse_args()

    os.makedirs(a.out, exist_ok=True)
    for old in os.listdir(a.out):
        if old.endswith(".webp"):
            os.remove(os.path.join(a.out, old))          # drop layers from earlier bakes
    layout = json.load(open(os.path.join(a.raw, "layout.json")))
    sizes = {}
    worst_black = 1.0

    def emit(name, arr):
        nonlocal worst_black
        path = os.path.join(a.out, name + ".webp")
        sizes[name] = save_webp(arr, path)
        worst_black = min(worst_black, black_kept(arr, path))

    emit("base_L", to_u8(load(os.path.join(a.raw, "base_L.png"))))
    emit("haze_L", to_u8(load(os.path.join(a.raw, "haze_L.png"))))
    for slot in ("l", "r"):
        for n in range(10):
            emit("crop_%s_%d_L" % (slot, n), to_u8(load(os.path.join(a.raw, "crop_%s_%d_L.png" % (slot, n)))))
            mask = np.asarray(Image.open(os.path.join(a.raw, "mask_%s_%d.png" % (slot, n))).convert("L"))
            emit("mask_%s_%d" % (slot, n), np.repeat(mask[:, :, None], 3, axis=2))

    layout["files"] = sorted(n + ".webp" for n in sizes)
    layout["blackThreshold"] = BLACK_THRESHOLD
    with open(os.path.join(a.out, "layout.json"), "w") as f:
        json.dump(layout, f, indent=2)

    preview = compose(a.out, layout, a.preview_age)
    os.makedirs("build/stage", exist_ok=True)
    Image.fromarray(preview).save("build/stage/final_%s.png" % a.preview_age)

    total = sum(sizes.values())
    light = sum(v for k, v in sizes.items() if not k.startswith("mask"))
    print("files:", len(sizes))
    print("light layers: %.2f MB, masks: %.2f MB, total: %.2f MB" % (light / 1e6, (total - light) / 1e6, total / 1e6))
    print("exact black kept after WebP decode (worst layer): %.4f" % worst_black)
    print("final frame: %.1f%% of pixels exactly #000000" % (100 * float((preview == 0).all(axis=2).mean())))


def decode(folder, name):
    return np.asarray(Image.open(os.path.join(folder, name + ".webp")).convert("RGB"), dtype=np.float64) / 255.0


def compose(folder, layout, age, level=1.0):
    """Python twin of the app's compositor: the base with the two digit crops pasted in (crops replace
    the base in their rectangles; the right crop fades in across the seam), the haze added on top, all
    times the flicker level."""
    W, H = layout["frame"]
    overlap = layout["overlap"]
    layer = decode(folder, "base_L").copy()
    for slot, digit in (("l", age[0]), ("r", age[1])):
        x0, y0, x1, y1 = layout["crops"][slot]
        crop = decode(folder, "crop_%s_%s_L" % (slot, digit))
        if slot == "r":
            ramp = np.clip(np.arange(x1 - x0) / overlap, 0.0, 1.0)[None, :, None]
            layer[y0:y1, x0:x1] = layer[y0:y1, x0:x1] * (1 - ramp) + crop * ramp
        else:
            layer[y0:y1, x0:x1] = crop
    haze = np.asarray(
        Image.open(os.path.join(folder, "haze_L.webp")).convert("RGB").resize((W, H), Image.BILINEAR),
        dtype=np.float64,
    ) / 255.0
    return np.clip(np.round((layer + haze) * level * 255.0), 0, 255).astype(np.uint8)


if __name__ == "__main__":
    main()