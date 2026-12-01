"""Builds lab-server.zip on the Desktop for the Colab upload, with forward-slash paths.
Leaves out caches and test artefacts. Run: python lab-server/make_zip.py"""
import pathlib
import zipfile

HERE = pathlib.Path(__file__).resolve().parent
OUT = pathlib.Path.home() / "Desktop" / "lab-server.zip"
SKIP = {"__pycache__", ".hypothesis", ".pytest_cache"}

with zipfile.ZipFile(OUT, "w", zipfile.ZIP_DEFLATED) as z:
    for p in sorted(HERE.rglob("*")):
        rel = p.relative_to(HERE.parent)
        if p.is_dir() or any(part in SKIP for part in rel.parts) or p.name == "make_zip.py":
            continue
        z.write(p, rel.as_posix())
print(OUT, round(OUT.stat().st_size / 1e6, 2), "MB")
