"""
Pack the baked pumpkin stage (AC-12) for the app, and check it.

    python scripts/pack_pumpkin.py [--raw build/stage/raw] [--out app/src/main/assets/stage] [--check 21]

Input: the layers from `blender -b -P scripts/render_stage.py -- --scene pumpkin --bake`.
Each layer exists as "full" (all lights) and "studio" (inner glow off). The glow layer is
full - studio, so at full glow the app's blend gives back the full render exactly; the app scales
the glow by the bad-night flicker.

Output (WebP: lossy at quality 88, masks lossless):
  floor.webp            backdrop and floor, studio light, no pumpkin shadow
  floor_shadow.webp     grey: the pumpkin's contact shadow (multiply; the app can lighten and
                        widen it as the pumpkin rises)
  floor_glow.webp       the glow pool on the floor (add, times the glow)
  body.webp             the uncarved pumpkin and stem, RGBA (moves with the bob)
  body_glow.webp        what the glow adds on the uncarved pumpkin (add)
  digit_{l,r}_{0-9}.webp      RGBA: the carved digit over the body; alpha is a soft mask, so the
                              crop blends in with no seam
  digit_{l,r}_{0-9}_glow.webp the glow the carving adds, on top of body_glow, same mask
  mask_{l,r}_{0-9}.webp the digit's glowing area (ghosts hide behind it)
  layout.json

--check AGE builds the app's blend for that age at full glow and compares it with a single
render (ref_<age>.png in the raw folder), to prove there is no seam.
"""
import argparse
import json
import os

import numpy as np
from PIL import Image, ImageFilter

WEBP_METHOD = 6
WEBP_QUALITY = 88
MASK_GROW_PX = 90        # at full size: the cut walls, skin glow and bloom around a digit
MASK_FEATHER_PX = 24
EDGE_FADE_PX = 96        # at full size: the mask fades to 0 over this distance at each crop edge
SHADOW_EDGE_FADE = 0.22  # share of the frame width over which the shadow fades out at each edge
KEEP_BELOW_R = 0.55      # floor layers are cleaned behind the pumpkin only above centre + this many radii
BEHIND_GROW_PX = 120     # at full size: how far past the pumpkin's outline the old digit glow reached
DIFF_THRESHOLD = 0.06    # carved crop vs uncarved body; above this the pixel belongs to the digit


def load(path, mode="RGB"):
    return np.asarray(Image.open(path).convert(mode), dtype=np.float64) / 255.0


def u8(a):
    return np.clip(np.round(a * 255.0), 0, 255).astype(np.uint8)


def save(arr, path, mode=None):
    # Lossy is fine here: the stage has no exact-black areas any more. Lossless came to about 10x the
    # 2-3 MB budget. Masks stay lossless, so the edges are clean.
    img = Image.fromarray(u8(arr), mode)
    if mode == "L":
        img.save(path, "WEBP", lossless=True, method=WEBP_METHOD)
    else:
        img.save(path, "WEBP", quality=WEBP_QUALITY, alpha_quality=100, method=WEBP_METHOD)
    return os.path.getsize(path)


def soft_mask(mask, scale):
    """Grow the digit's glowing area, then feather it, so the crop covers the walls and the glow."""
    img = Image.fromarray(u8(mask), "L")
    # Grow by blurring and keeping anything the blur reaches (MaxFilter was far too slow at full size).
    grow = max(2.0, MASK_GROW_PX * scale / 2.0)
    img = img.filter(ImageFilter.GaussianBlur(grow)).point(lambda v: 255 if v > 4 else 0)
    img = img.filter(ImageFilter.GaussianBlur(max(1.0, MASK_FEATHER_PX * scale / 2.0)))
    return np.asarray(img, dtype=np.float64) / 255.0


def premul(rgba):
    return rgba[..., :3] * rgba[..., 3:4]


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--raw", default="build/stage/raw")
    p.add_argument("--out", default="app/src/main/assets/stage")
    p.add_argument("--check", default=None, help="age to check against ref_<age>.png")
    args = p.parse_args()
    raw, out = args.raw, args.out
    os.makedirs(out, exist_ok=True)
    layout = json.load(open(os.path.join(raw, "layout.json")))
    s = layout["scale"]
    def rect(slot):
        return [int(round(v * s)) for v in layout["crops"][slot]]

    sizes = {}
    floor_full = load(os.path.join(raw, "floor_full.png"))
    floor_studio = load(os.path.join(raw, "floor_studio.png"))
    floor_open = load(os.path.join(raw, "floor_open.png"))
    shadow = np.clip(floor_studio / np.maximum(floor_open, 1.0 / 255.0), 0.0, 1.0).mean(axis=2)
    floor_glow = np.clip(floor_full - floor_studio, 0.0, 1.0)
    # Behind the pumpkin the floor layers hold things that only the pumpkin itself hid: the floor's
    # cast shadow behind it (black) and, in older bakes, the glowing "88" stand-in digits with their
    # bloom. The app draws the pumpkin smaller and lets it float, so these would show at its edges.
    # Clear them above the pumpkin's lower part; the contact shadow and the glow pool stay.
    body_a = load(os.path.join(raw, "body_studio.png"), "RGBA")[..., 3]
    cy = layout["pumpkinCentre"][1] * s
    r = layout["pumpkinRadiusPx"] * s
    rows = (np.arange(body_a.shape[0]) < cy + KEEP_BELOW_R * r)[:, None]
    grown = Image.fromarray(u8(body_a), "L").filter(ImageFilter.GaussianBlur(max(2.0, BEHIND_GROW_PX * s / 2.0)))
    grown = (np.asarray(grown, dtype=np.float64) / 255.0 > 0.02)
    floor_glow[grown & rows] = 0.0
    shadow[(body_a > 0.5) & rows] = 1.0
    # The app draws the shadow scaled with the smaller pumpkin, so it must fade out before the frame's
    # edges (the key light's shadow reaches the right edge); otherwise its border shows as a line.
    sh_h, sh_w = shadow.shape
    edge = max(2, int(SHADOW_EDGE_FADE * sh_w))
    wx = np.clip(np.minimum(np.arange(sh_w), np.arange(sh_w)[::-1]) / edge, 0.0, 1.0)
    wy = np.clip(np.minimum(np.arange(sh_h), np.arange(sh_h)[::-1]) / edge, 0.0, 1.0)
    shadow = 1.0 - (1.0 - shadow) * (wy[:, None] * wx[None, :])
    sizes["floor.webp"] = save(floor_open, os.path.join(out, "floor.webp"))
    sizes["floor_shadow.webp"] = save(shadow, os.path.join(out, "floor_shadow.webp"), "L")
    sizes["floor_glow.webp"] = save(floor_glow, os.path.join(out, "floor_glow.webp"))

    body_full = load(os.path.join(raw, "body_full.png"), "RGBA")
    body_studio = load(os.path.join(raw, "body_studio.png"), "RGBA")
    body_glow = np.clip(premul(body_full) - premul(body_studio), 0.0, 1.0)
    sizes["body.webp"] = save(body_studio, os.path.join(out, "body.webp"), "RGBA")
    sizes["body_glow.webp"] = save(body_glow, os.path.join(out, "body_glow.webp"))

    digits = {}
    for slot in ("l", "r"):
        x0, y0, x1, y1 = rect(slot)
        for d in "0123456789":
            fs = os.path.join(raw, "crop_%s_%s_studio.png" % (slot, d))
            if not os.path.exists(fs):
                continue
            studio = load(fs, "RGBA")
            full = load(os.path.join(raw, "crop_%s_%s_full.png" % (slot, d)), "RGBA")
            h, w = studio.shape[:2]
            # Where the carving changes the pumpkin: compare with the uncarved body. (The object-index
            # mask from Blender misses most of the hole, because the glow layers are see-through.)
            bf = body_full[y0:y0 + h, x0:x0 + w]
            change = np.abs(premul(full) - premul(bf)).max(axis=2)
            hard = (change > DIFF_THRESHOLD).astype(np.float64)
            hard_img = Image.fromarray(u8(hard), "L").filter(ImageFilter.MinFilter(3)).filter(ImageFilter.MaxFilter(3))
            hard = np.asarray(hard_img, dtype=np.float64) / 255.0       # specks of render noise removed
            m = soft_mask(hard, s)
            # Fade the mask out toward the crop's edges, so a crop never ends in a hard line
            # (the bloom of one digit can reach the edge of its crop).
            edge = max(2, int(EDGE_FADE_PX * s))
            ramp_x = np.clip(np.minimum(np.arange(w), np.arange(w)[::-1]) / edge, 0.0, 1.0)
            ramp_y = np.clip(np.minimum(np.arange(h), np.arange(h)[::-1]) / edge, 0.0, 1.0)
            m = m * ramp_y[:, None] * ramp_x[None, :]
            glow = np.clip(premul(full) - premul(studio) - body_glow[y0:y0 + h, x0:x0 + w], 0.0, 1.0)
            rgba = np.dstack([studio[..., :3], m * studio[..., 3]])
            sizes["digit_%s_%s.webp" % (slot, d)] = save(rgba, os.path.join(out, "digit_%s_%s.webp" % (slot, d)), "RGBA")
            sizes["digit_%s_%s_glow.webp" % (slot, d)] = save(np.dstack([glow, m]), os.path.join(out, "digit_%s_%s_glow.webp" % (slot, d)), "RGBA")
            sizes["mask_%s_%s.webp" % (slot, d)] = save(hard, os.path.join(out, "mask_%s_%s.webp" % (slot, d)), "L")
            digits[(slot, d)] = (rgba, np.dstack([glow, m]))

    layout["files"] = sorted(sizes)
    json.dump(layout, open(os.path.join(out, "layout.json"), "w"), indent=2)
    total = sum(sizes.values())
    print("files %d, total %.2f MB" % (len(sizes), total / 1e6))

    if args.check:
        age = args.check
        # The app's blend at full glow, at rest.
        img = floor_open * shadow[..., None] + floor_glow
        a = body_studio[..., 3:4]
        img = img * (1 - a) + body_studio[..., :3] * a + body_glow
        for slot, d in (("l", age[0]), ("r", age[1])):
            rgba, glow = digits[(slot, d)]
            x0, y0, _, _ = rect(slot)
            h, w = rgba.shape[:2]
            region = img[y0:y0 + h, x0:x0 + w]
            ma = rgba[..., 3:4]
            region[:] = region * (1 - ma) + rgba[..., :3] * ma + glow[..., :3] * glow[..., 3:4]
        img = np.clip(img, 0, 1)
        ref = load(os.path.join(raw, "ref_%s.png" % age))
        diff = np.abs(img - ref).max(axis=2)
        Image.fromarray(u8(img)).save(os.path.join(raw, "blend_%s.png" % age))
        Image.fromarray(u8(np.clip(diff * 4, 0, 1)), "L").save(os.path.join(raw, "diff_%s.png" % age))
        print("check %s: mean diff %.4f, 99th pct %.4f, max %.4f (0-1 scale)" % (
            age, diff.mean(), np.percentile(diff, 99), diff.max()))


if __name__ == "__main__":
    main()
