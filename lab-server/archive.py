"""Safe handling of files a phone uploads (spec lab-call-phone-cache PC-6).

Only plain data files are accepted, never pickles: an allowlist of extensions, no path tricks, size caps. Arrays are
always loaded with allow_pickle=False, so a leaked app token cannot make the lab run code.
"""
from __future__ import annotations

import re
import zipfile
from pathlib import Path, PurePosixPath

import numpy as np

ALLOWED = {".png", ".jpg", ".mp4", ".npy", ".npz", ".safetensors", ".json", ".wav"}
MAX_FILE = 60 * 1024 * 1024          # one uploaded item
MAX_TOTAL = 200 * 1024 * 1024        # one zip, all entries
_NAME = re.compile(r"^[A-Za-z0-9_.-]{1,96}$")


class UnsafeFile(ValueError):
    """A name, type or size the lab refuses."""


def safe_name(name: str) -> str:
    """The plain file name, or UnsafeFile: no folders, no '..', no absolute or drive paths, no backslashes, an allowed
    extension only."""
    if not name or "\\" in name or "/" in name or ":" in name or name.startswith(".") or ".." in name:
        raise UnsafeFile(f"bad name {name[:40]!r}")
    if not _NAME.match(name):
        raise UnsafeFile(f"bad name {name[:40]!r}")
    if Path(name).suffix.lower() not in ALLOWED:
        raise UnsafeFile(f"type not allowed: {Path(name).suffix[:12]!r}")
    return name


def check_upload(name: str, size: int, limit: int = MAX_FILE) -> str:
    if size > limit:
        raise UnsafeFile(f"{name[:40]!r} is too big ({size} bytes)")
    return safe_name(name)


def safe_extract(zpath: Path, dest: Path, limit: int = MAX_FILE, total: int = MAX_TOTAL) -> list[Path]:
    """Extracts a flat zip of allowed files into [dest]. Refuses folders, traversal, absolute paths, symlinks, unknown
    types, and entries or totals over the caps. Nothing is written unless every entry passes."""
    out: list[Path] = []
    with zipfile.ZipFile(zpath) as z:
        infos = z.infolist()
        sum_size = 0
        for info in infos:
            p = PurePosixPath(info.filename)
            if info.is_dir() or len(p.parts) != 1 or p.is_absolute():
                raise UnsafeFile(f"bad entry {info.filename[:40]!r}")
            if (info.external_attr >> 16) & 0o170000 == 0o120000:
                raise UnsafeFile(f"symlink {info.filename[:40]!r}")
            check_upload(info.filename, info.file_size, limit)
            sum_size += info.file_size
            if sum_size > total:
                raise UnsafeFile("zip too big")
        dest.mkdir(parents=True, exist_ok=True)
        for info in infos:
            target = dest / info.filename
            with z.open(info) as src, open(target, "wb") as dst:
                read = 0
                while True:
                    chunk = src.read(1 << 20)
                    if not chunk:
                        break
                    read += len(chunk)
                    if read > info.file_size or read > limit:      # a lying header (zip bomb)
                        dst.close(); target.unlink(missing_ok=True)
                        raise UnsafeFile(f"{info.filename[:40]!r} is bigger than it says")
                    dst.write(chunk)
            out.append(target)
    return out


def load_npy(path: Path):
    """A .npy or .npz from a phone: never unpickled."""
    return np.load(path, allow_pickle=False)
