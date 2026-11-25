"""
Pack the baked stage layers for the app.

    python scripts/pack_stage.py [--raw build/stage/raw] [--out app/src/main/assets/stage]

Steps:
1. Overlap correction. Light adds up in linear space, but the app adds the left-lamp and right-lamp
   images in sRGB space. Where both lamps light a pixel, plain sRGB addition overshoots. For every
   left/right pair we compute the true both-lamps value C = sRGB(linear(L) + linear(R)) and scale both
   images by C / (L + R). Both lamps at full light then add up to exactly C; when one lamp dims, its
   share fades out with it. The haze is corrected the same way, on top of the base layer.
2. Exact black. Channels at or below BLACK_THRESHOLD (out of 255) become 0, only where all three
   channels are that dark. Nothing is done at runtime, so faint haze and soft shadow edges survive.
3. WebP, lossless. Lossy WebP turned up to a quarter of the exact-black pixels into near-black after
   decode, so every layer is lossless (about 2 MB in total). The black check is still run and reported.
4. layout.json is copied, with the list of files.

Also writes build/stage/final_<age>.png: the app's blend at full light, for checking.
"""
import argparse
import json
import os
import shutil

import numpy as np
from PIL import Image

BLACK_THRESHOLD = 2
WEBP_QUALITY = 90
WEBP_METHOD = 6


def srgb_to_linear(c):
    return np.where(c <= 0.04045, c / 12.92, ((c + 0.055) / 1.055) ** 2.4)


def linear_to_srgb(c):
    c = np.clip(c, 0.0, 1.0)
    return np.where(c <= 0.0031308, c * 12.92, 1.055 * np.power(c, 1.0 / 2.4) - 0.055)


def load(path):
    return np.asarray(Image.open(path).convert("RGB"), dtype=np.float64) / 255.0


def correct_pair(a, b, under=None):
    """Scale a and b so that a + b equals the true both-lamps value. If `under` is given (the layer
    the pair is added on top of), the target is sRGB(lin(under) + lin(a) + lin(b)) - under."""
    if under is None:
        target = linear_to_srgb(srgb_to_linear(a) + srgb_to_linear(b))
    else:
        total = linear_to_srgb(srgb_to_linear(under) + srgb_to_linear(a) + srgb_to_linear(b))
        target = np.clip(total - under, 0.0, None)
    s = a + b
    k = np.where(s > 1e-6, np.minimum(target / np.maximum(s, 1e-6), 1.0), 1.0)
    return a * k, b * k


def to_u8(img):
    out = np.clip(np.round(img * 255.0), 0, 255).astype(np.uint8)
    dark = (out <= BLACK_THRESHOLD).all(axis=2)
    out[dark] = 0
    return out


def save_webp(arr, path, lossless=False):
    im = Image.fromarray(arr)
    if lossless:
        im.save(path, "WEBP", lossless=True, method=WEBP_METHOD)
    else:
        im.save(path, "WEBP", quality=WEBP_QUALITY, method=WEBP_METHOD)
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
    p.add_argument("--preview-age", default="21")
    a = p.parse_args()

    os.makedirs(a.out, exist_ok=True)
    layout = json.load(open(os.path.join(a.raw, "layout.json")))
    sizes = {}
    worst_black = 1.0
    packed = {}

    def emit(name, arr, lossless=True):
        nonlocal worst_black
        path = os.path.join(a.out, name + ".webp")
        sizes[name] = save_webp(arr, path, lossless)
        worst_black = min(worst_black, black_kept(arr, path))
        packed[name] = arr

    # Base (plinth, housings, bulbs).
    bl, br = correct_pair(load(os.path.join(a.raw, "base_L.png")), load(os.path.join(a.raw, "base_R.png")))
    emit("base_L", to_u8(bl))
    emit("base_R", to_u8(br))

    # Haze, half size, corrected on top of the base at the same size.
    hl_raw = load(os.path.join(a.raw, "haze_L.png"))
    hr_raw = load(os.path.join(a.raw, "haze_R.png"))
    hh, hw = hl_raw.shape[:2]
    base_small = np.asarray(
        Image.fromarray(to_u8(bl + br)).resize((hw, hh), Image.BILINEAR), dtype=np.float64
    ) / 255.0
    hl, hr = correct_pair(hl_raw, hr_raw, under=base_small)
    emit("haze_L", to_u8(hl))
    emit("haze_R", to_u8(hr))

    # Digit crops and masks.
    for slot in ("l", "r"):
        for n in range(10):
            cl, cr = correct_pair(
                load(os.path.join(a.raw, "crop_%s_%d_L.png" % (slot, n))),
                load(os.path.join(a.raw, "crop_%s_%d_R.png" % (slot, n))),
            )
            emit("crop_%s_%d_L" % (slot, n), to_u8(cl))
            emit("crop_%s_%d_R" % (slot, n), to_u8(cr))
            mask = np.asarray(Image.open(os.path.join(a.raw, "mask_%s_%d.png" % (slot, n))).convert("L"))
            emit("mask_%s_%d" % (slot, n), np.repeat(mask[:, :, None], 3, axis=2), lossless=True)

    layout["files"] = sorted(n + ".webp" for n in sizes)
    layout["blackThreshold"] = BLACK_THRESHOLD
    with open(os.path.join(a.out, "layout.json"), "w") as f:
        json.dump(layout, f, indent=2)

    # Preview of the app's blend at full light (same maths as StageCompositor).
    preview = compose(a.out, layout, a.preview_age)
    os.makedirs("build/stage", exist_ok=True)
    Image.fromarray(preview).save("build/stage/final_%s.png" % a.preview_age)

    total = sum(sizes.values())
    light = sum(v for k, v in sizes.items() if not k.startswith("mask"))
    print("files:", len(sizes))
    print("light layers: %.2f MB, masks: %.2f MB, total: %.2f MB" % (light / 1e6, (total - light) / 1e6, total / 1e6))
    print("exact black kept after WebP decode (worst layer): %.4f" % worst_black)
    frame_black = float((preview == 0).all(axis=2).mean())
    print("final frame: %.1f%% of pixels exactly #000000" % (100 * frame_black))


def decode(folder, name):
    return np.asarray(Image.open(os.path.join(folder, name + ".webp")).convert("RGB"), dtype=np.float64) / 255.0


def compose(folder, layout, age, left_level=1.0, right_level=1.0):
    """Python twin of the app's compositor: per lamp, base with the two digit crops pasted in (crops
    replace the base in their rectangles; the right crop fades in across the seam), then the haze added
    on top; the two lamps are added together, each times its flicker level."""
    W, H = layout["frame"]
    overlap = layout["overlap"]
    frame = np.zeros((H, W, 3))
    for tag, level in (("L", left_level), ("R", right_level)):
        layer = decode(folder, "base_" + tag).copy()
        for slot, digit in (("l", age[0]), ("r", age[1])):
            x0, y0, x1, y1 = layout["crops"][slot]
            crop = decode(folder, "crop_%s_%s_%s" % (slot, digit, tag))
            if slot == "r":
                ramp = np.clip(np.arange(x1 - x0) / overlap, 0.0, 1.0)[None, :, None]
                layer[y0:y1, x0:x1] = layer[y0:y1, x0:x1] * (1 - ramp) + crop * ramp
            else:
                layer[y0:y1, x0:x1] = crop
        haze = np.asarray(
            Image.open(os.path.join(folder, "haze_%s.webp" % tag)).convert("RGB").resize((W, H), Image.BILINEAR),
            dtype=np.float64,
        ) / 255.0
        frame += (layer + haze) * level
    return np.clip(np.round(frame * 255.0), 0, 255).astype(np.uint8)


if __name__ == "__main__":
    main()
