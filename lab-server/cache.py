"""Sessions, clip cache and sentence splitting for the Hauntspan lab (spec future-self-realistic).

Everything a session owns lives under one temp folder, so wiping a session is one rmtree. Nothing here
logs anything.
"""
from __future__ import annotations

import hashlib
import os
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
# Spec lab-call-phone-cache PC-6: everything of a session goes 15 min after its last request.
SESSION_IDLE_S = 15 * 60
# Spec future-self-background-preparation BP-14, BP-15: a build with no status poll for 3 min is abandoned; no build runs past
# the deadline (15 min until set from measured builds: 2 x the slowest normal one). Env PREP_GRACE_S / PREP_DEADLINE_S override.
PREP_GRACE_S = 180.0
PREP_DEADLINE_S = 900.0
_SESSION_ID = re.compile(r"^[A-Za-z0-9_-]{16,64}$")
_CLIP_NAME = re.compile(r"^[a-z0-9_]{1,40}\.(mp4|wav|png|safetensors)$")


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
    # Spec lab-call-phone-cache: the last request (15 min idle wipe), the age bucket per timeline, and the consent record
    # (sha256, time) kept instead of trusting the file; True when the session was opened from the phone's cache.
    last_used: float = 0.0
    buckets: dict[str, int] = field(default_factory=dict)
    consent: dict = field(default_factory=dict)
    cached: bool = False
    # Spec lab-call-no-answer NA-1: the /speak jobs of this session by request id, and one render at a time.
    speaks: dict = field(default_factory=dict)
    voice_jobs: dict = field(default_factory=dict)          # spec lab-call-speed SP-6: voices being made ahead, by clip key
    render_lock: threading.Lock = field(default_factory=threading.Lock)
    avatar_lock: threading.Lock = field(default_factory=threading.Lock)     # task 14: one avatar preparation at a time per session
    avatars_ready: set = field(default_factory=set)                         # timelines whose lip-sync avatar is made
    # Spec future-self-background-preparation BP-14, BP-15: when the build started (0 = none running), the last status poll,
    # and the longest gap between polls (logged, to check the grace period against real Android polling).
    build_started: float = 0.0
    last_poll: float = 0.0
    poll_gap_max: float = 0.0
    cancel_reason: str = "deleted"          # why a wipe stopped the build: deleted (DELETE, close, /data), grace, deadline, ttl

    def building(self) -> bool:
        return self.build_started > 0 and not self.done and self.error is None

    def polled(self, now: float) -> None:
        if self.building():
            self.poll_gap_max = max(self.poll_gap_max, now - (self.last_poll or self.build_started))
        self.last_poll = now

    def profile(self, timeline: str) -> str:
        """"declining" or "healthy": the voice and motion profile of a timeline."""
        return "declining" if timeline == self.declining else "healthy"

    def path(self, name: str) -> Path:
        return self.root / name


class SessionStore:
    """Session folders under [root]. A session is wiped after [idle] seconds without a request (spec
    lab-call-phone-cache: 15 min) or [ttl] seconds after it was made, whichever comes first."""

    def __init__(self, root: Path, ttl: float = SESSION_TTL_S, clock=time.time, idle: float = SESSION_IDLE_S,
                 grace: float | None = None, deadline: float | None = None):
        self.root = Path(root)
        self.root.mkdir(parents=True, exist_ok=True)
        self.ttl = ttl
        self.idle = idle
        self.grace = grace if grace is not None else float(os.environ.get("PREP_GRACE_S", PREP_GRACE_S))
        self.deadline = deadline if deadline is not None else float(os.environ.get("PREP_DEADLINE_S", PREP_DEADLINE_S))
        self.clock = clock
        self._sessions: dict[str, Session] = {}
        self._lock = threading.Lock()
        self.on_wipe: list = []          # task 14: called with the folder of every wiped session (close, idle, expiry, deletion)

    def create(self) -> Session:
        sid = secrets.token_urlsafe(18)
        root = self.root / sid
        root.mkdir(parents=True)
        now = self.clock()
        s = Session(id=sid, root=root, created=now, last_used=now)
        with self._lock:
            self._sessions[sid] = s
        return s

    def get(self, sid: str) -> Session | None:
        if not valid_session_id(sid):
            return None
        self.sweep()
        with self._lock:
            s = self._sessions.get(sid)
            if s is not None:
                s.last_used = self.clock()
            return s

    def newest_done(self) -> Session | None:
        """The most recently made session whose setup has finished (the speed self-checks on Modal use it)."""
        self.sweep()
        with self._lock:
            done = [s for s in self._sessions.values() if s.done and s.error is None]
        return max(done, key=lambda s: s.created, default=None)

    def wipe(self, sid: str) -> bool:
        with self._lock:
            s = self._sessions.pop(sid, None)
        target = (self.root / sid) if valid_session_id(sid) else None
        existed = s is not None or (target is not None and target.exists())
        if target is not None:
            for fn in self.on_wipe:
                try:
                    fn(target)
                except Exception:      # noqa: BLE001 - a hook never stops the wipe
                    pass
            shutil.rmtree(target, ignore_errors=True)
        return existed

    def sweep(self) -> int:
        """Wipes sessions idle too long or past the TTL. Returns how many were wiped.
        While a session is building (spec future-self-background-preparation BP-14, BP-15) the idle rule is replaced by two
        bounds: no status poll for [grace] seconds (an abandoned build) or a build longer than [deadline]. The TTL still holds."""
        now = self.clock()
        old: list[tuple[str, str]] = []
        with self._lock:
            for sid, s in self._sessions.items():
                if now - s.created > self.ttl:
                    old.append((sid, "ttl"))
                elif s.building():
                    if now - (s.last_poll or s.build_started) > self.grace:
                        old.append((sid, "grace"))
                    elif now - s.build_started > self.deadline:
                        old.append((sid, "deadline"))
                elif now - (s.last_used or s.created) > self.idle:
                    old.append((sid, "idle"))
        for sid, why in old:
            s = self._sessions.get(sid)
            if s is not None and s.building():
                s.cancel_reason = why
            self.wipe(sid)
        return len(old)

    def wipe_all(self) -> None:
        with self._lock:
            ids = list(self._sessions)
        for sid in ids:
            self.wipe(sid)
        shutil.rmtree(self.root, ignore_errors=True)
        self.root.mkdir(parents=True, exist_ok=True)
