"""Sessions, clip cache and sentence splitting for the Hauntspan lab (spec future-self-realistic).

Everything a session owns lives under one temp folder, so wiping a session is one rmtree. Nothing here
logs anything.
"""
from __future__ import annotations

import hashlib
import re
import secrets
import shutil
import threading
import time
import unicodedata
from dataclasses import dataclass, field
from pathlib import Path

TIMELINES = ("as_is", "fixed")
SESSION_TTL_S = 2 * 60 * 60
_SESSION_ID = re.compile(r"^[A-Za-z0-9_-]{16,64}$")
_CLIP_NAME = re.compile(r"^[a-z0-9_]{1,40}\.(mp4|wav|png)$")


def normalize_text(text: str) -> str:
    """The form used for cache keys: NFC, single spaces, trimmed. Case and punctuation are kept,
    because they change how the line is spoken."""
    return " ".join(unicodedata.normalize("NFC", text).split())


def clip_key(session_id: str, timeline: str, text: str) -> str:
    """Stable cache key: sha256 of session, timeline and normalised text (FR-A.6)."""
    raw = "\x1f".join((session_id, timeline, normalize_text(text))).encode("utf-8")
    return hashlib.sha256(raw).hexdigest()[:32]


# Ends a sentence: . ! ? or … (and runs of them), plus closing quotes or brackets, then a space.
_END = re.compile(r"""([.!?\u2026]+["'\u201d\u2019)\]]*)(\s+)""")
_ABBREV = {"mr.", "mrs.", "ms.", "dr.", "st.", "vs.", "e.g.", "i.e.", "etc.", "approx.", "no."}


def split_sentences(text: str) -> list[str]:
    """Splits a reply into sentences for one clip each. Never drops or reorders text: joining the
    result with single spaces gives the input with its whitespace collapsed."""
    t = " ".join(text.split())
    if not t:
        return []
    out: list[str] = []
    start = 0
    for m in _END.finditer(t):
        end = m.end(1)
        piece = t[start:end]
        last_word = piece.rsplit(" ", 1)[-1].lower()
        # "3.5 hours" has no space after the dot, so it never matches; abbreviations are skipped.
        if last_word in _ABBREV:
            continue
        if piece.strip():
            out.append(piece.strip())
        start = m.end(2)
    rest = t[start:].strip()
    if rest:
        out.append(rest)
    return out


def valid_session_id(sid: str) -> bool:
    return bool(_SESSION_ID.match(sid or ""))


def valid_clip_name(name: str) -> bool:
    return bool(_CLIP_NAME.match(name or ""))


@dataclass
class Session:
    id: str
    root: Path
    created: float
    ages: dict[str, float] = field(default_factory=dict)
    stage: str = "queued"
    progress: float = 0.0
    done: bool = False
    error: str | None = None
    clips: dict[str, dict[str, str]] = field(default_factory=dict)   # timeline -> {name: file}
    voice: object = None          # model-specific voice handle (embedding), in memory only
    cursor: dict[str, float] = field(default_factory=dict)            # timeline -> seconds into the idle loop
    # Which timeline is the declining self: it speaks slower and moves with damped amplitude.
    declining: str = "as_is"
    lock: threading.Lock = field(default_factory=threading.Lock)

    def profile(self, timeline: str) -> str:
        """"declining" or "healthy": the voice and motion profile of a timeline."""
        return "declining" if timeline == self.declining else "healthy"

    def path(self, name: str) -> Path:
        return self.root / name


class SessionStore:
    """Session folders under [root]. Old sessions are wiped after [ttl] seconds."""

    def __init__(self, root: Path, ttl: float = SESSION_TTL_S, clock=time.time):
        self.root = Path(root)
        self.root.mkdir(parents=True, exist_ok=True)
        self.ttl = ttl
        self.clock = clock
        self._sessions: dict[str, Session] = {}
        self._lock = threading.Lock()

    def create(self) -> Session:
        sid = secrets.token_urlsafe(18)
        root = self.root / sid
        root.mkdir(parents=True)
        s = Session(id=sid, root=root, created=self.clock())
        with self._lock:
            self._sessions[sid] = s
        return s

    def get(self, sid: str) -> Session | None:
        if not valid_session_id(sid):
            return None
        self.sweep()
        with self._lock:
            return self._sessions.get(sid)

    def wipe(self, sid: str) -> bool:
        with self._lock:
            s = self._sessions.pop(sid, None)
        target = (self.root / sid) if valid_session_id(sid) else None
        existed = s is not None or (target is not None and target.exists())
        if target is not None:
            shutil.rmtree(target, ignore_errors=True)
        return existed

    def sweep(self) -> int:
        """Wipes sessions older than the TTL. Returns how many were wiped."""
        now = self.clock()
        with self._lock:
            old = [sid for sid, s in self._sessions.items() if now - s.created > self.ttl]
        for sid in old:
            self.wipe(sid)
        return len(old)

    def wipe_all(self) -> None:
        with self._lock:
            ids = list(self._sessions)
        for sid in ids:
            self.wipe(sid)
        shutil.rmtree(self.root, ignore_errors=True)
        self.root.mkdir(parents=True, exist_ok=True)
