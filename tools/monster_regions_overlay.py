"""Draw the Stitched Monster's body-part regions over the art, to tune them (spec stitched-monster).

Reads the polygons straight from MonsterRegions.kt (the one data file), so the picture always
matches the app.

    python tools/monster_regions_overlay.py  ->  build/stage/monster_regions.png
"""
import os
import re

from PIL import Image, ImageDraw

ROOT = os.path.join(os.path.dirname(__file__), "..")
ART = os.path.join(ROOT, "app", "src", "main", "res", "drawable-nodpi", "monster_base.png")
SRC = os.path.join(ROOT, "app", "src", "main", "java", "com", "watchage", "ui", "trends", "monster", "MonsterRegions.kt")
OUT = os.path.join(ROOT, "build", "stage", "monster_regions.png")

COLOURS = ["#ff5050", "#50ff50", "#5080ff", "#ffd050", "#ff50ff", "#50ffff", "#ffffff", "#ff9a30", "#b080ff"]

text = open(SRC, encoding="utf-8").read()
# Each poly(...) belongs to the nearest "BodyPart.X to listOf(" before it.
block = text[text.index("val regions"):text.index("FRONT_TO_BACK")]
parts = {}
current = None
for m in re.finditer(r"BodyPart\.(\w+) to listOf\(|poly\(([^)]*)\)", block):
    if m.group(1):
        current = m.group(1)
        parts.setdefault(current, [])
    elif current:
        parts[current].append(m.group(2))
im = Image.open(ART).convert("RGB")
w, h = im.size
d = ImageDraw.Draw(im)
for k, (name, polys) in enumerate(parts.items()):
    for poly in polys:
        nums = [float(v.strip().rstrip("f")) for v in poly.split(",") if v.strip()]
        pts = [(nums[i] * w, nums[i + 1] * h) for i in range(0, len(nums), 2)]
        d.line(pts + [pts[0]], fill=COLOURS[k % len(COLOURS)], width=3)
        d.text((pts[0][0] + 3, pts[0][1] + 3), name, fill=COLOURS[k % len(COLOURS)])
os.makedirs(os.path.dirname(OUT), exist_ok=True)
im.save(OUT)
print("wrote", OUT, len(parts), "parts")
