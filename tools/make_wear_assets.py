"""Makes the static images for the watch (spec .kiro/specs/wear): the app icon, the watch face
preview, the two clock hands and the flicker frames. Re-run after a stage re-bake.

    python tools/make_wear_assets.py
"""
import json
import os
import random

from PIL import Image, ImageDraw, ImageFilter

ROOT = os.path.join(os.path.dirname(__file__), "..")
STAGE = os.path.join(ROOT, "app", "src", "main", "assets", "stage")
WEAR_RES = os.path.join(ROOT, "wear", "src", "main", "res", "drawable-nodpi")
FACE_RES = os.path.join(ROOT, "watchface", "src", "main", "res", "drawable-nodpi")
FACE = 450   # the watch face's coordinate size

layout = json.load(open(os.path.join(STAGE, "layout.json")))
cx, cy = layout["pumpkinCentre"]
r = layout["pumpkinRadiusPx"] * 1.22
box = (int(cx - r), int(cy - r * 1.06), int(cx + r), int(cy + r * 0.94))
body = Image.open(os.path.join(STAGE, "body.webp")).convert("RGBA").crop(box)

os.makedirs(WEAR_RES, exist_ok=True)
os.makedirs(FACE_RES, exist_ok=True)

# App and Tile-preview icon: the pumpkin (no digits) on transparent.
body.resize((192, 192), Image.LANCZOS).save(os.path.join(WEAR_RES, "ic_pumpkin.png"))

# Watch face base: the pumpkin without digits, on black, round. The face shows it under the pumpkin
# complication, so the pumpkin is there even before the phone has sent the age.
base = Image.new("RGBA", (FACE, FACE), (0, 0, 0, 255))
base.alpha_composite(body.resize((FACE, FACE), Image.LANCZOS))
base.convert("RGB").save(os.path.join(FACE_RES, "pumpkin_base.png"))

# Watch face preview: the pumpkin with a sample age, on black, round.
preview = Image.new("RGBA", (FACE, FACE), (0, 0, 0, 255))
big = body.resize((FACE, FACE), Image.LANCZOS)
preview.alpha_composite(big)
for slot, d in (("l", "2"), ("r", "1")):
    x0, y0, _, _ = layout["crops"][slot]
    digit = Image.open(os.path.join(STAGE, "digit_%s_%s.webp" % (slot, d))).convert("RGBA")
    glow = Image.open(os.path.join(STAGE, "digit_%s_%s_glow.webp" % (slot, d))).convert("RGBA")
    full = Image.new("RGBA", (layout["frame"][0], layout["frame"][1]), (0, 0, 0, 0))
    full.alpha_composite(digit, (x0, y0))
    crop = full.crop(box).resize((FACE, FACE), Image.LANCZOS)
    preview.alpha_composite(crop)
    g = Image.new("RGB", (layout["frame"][0], layout["frame"][1]), (0, 0, 0))
    a = glow.split()[3]
    g.paste(glow.convert("RGB"), (x0, y0), a)
    gl = g.crop(box).resize((FACE, FACE), Image.LANCZOS)
    preview = Image.fromarray(__import__("numpy").clip(
        __import__("numpy").asarray(preview.convert("RGB"), dtype="int32") + __import__("numpy").asarray(gl, dtype="int32"), 0, 255
    ).astype("uint8")).convert("RGBA")
mask = Image.new("L", (FACE, FACE), 0)
ImageDraw.Draw(mask).ellipse((0, 0, FACE - 1, FACE - 1), fill=255)
black = Image.new("RGBA", (FACE, FACE), (0, 0, 0, 255))
preview = Image.composite(preview, black, mask)
preview.convert("RGB").save(os.path.join(FACE_RES, "preview.png"))


# Clock hands: thin, warm off-white with a soft dark edge so they read over the pumpkin.
def hand(name, width, length, tail):
    w, h = width + 8, length + tail
    im = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rounded_rectangle((4, 0, 4 + width - 1, h - 1), radius=width // 2, fill=(0, 0, 0, 150))
    shadow = im.filter(ImageFilter.GaussianBlur(2))
    im = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    im.alpha_composite(shadow)
    ImageDraw.Draw(im).rounded_rectangle((5, 1, 3 + width - 1, h - 2), radius=width // 2, fill=(246, 232, 214, 255))
    im.save(os.path.join(FACE_RES, name))
    return w, h

hour = hand("hand_hour.png", 7, 112, 18)
minute = hand("hand_minute.png", 5, 170, 22)

# Flicker frames: made by tools/make_face_flicker.py from the age's glow, so only the age flickers.

# The 3-second sequence at 10 frames a second. Each dark or bright moment lasts at least 2 frames,
# so a flash (dark then bright) takes at least 0.4 s: at most 2.5 flashes a second.
rng = random.Random(11)
seq = []
while len(seq) < 28:
    dark = rng.choice([2, 3, 4, 5])
    seq += [dark] * rng.choice([2, 2, 3])
    seq += [rng.choice([0, 0, 1])] * rng.choice([2, 3, 4])
seq = seq[:28] + [0, 0]
# The frame list is written into watchface/src/main/res/raw/watchface.xml (SequenceImages).
print("frames", seq)
print("hour", hour, "minute", minute)
