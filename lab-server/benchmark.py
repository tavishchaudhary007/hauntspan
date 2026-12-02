"""Spec lab-call-speed SP-1: the notebook's benchmark cell (7d). It renders one fixed line on the newest session through the local
lab, with the flags you choose, and prints the stage table, so each speed task has a before and an after from one Colab session.

Run it with nothing else calling the lab (stop the keep-alive cell first). Not exposed through the Worker: it talks to the lab on
127.0.0.1 with the lab token. Reads the lab log for the request's `timing` line, so the log must be the file the server writes to.
"""
from __future__ import annotations

import glob
import json
import os
import re
import shutil
import sys
import time
import urllib.request
from pathlib import Path

WALL_ORDER = ["queued", "tts", "age_voice", "motion", "lipsync", "composite"]
# Substages of lp.execute / the MuseTalk steps, in pipeline order, for the table.
SUB_ORDER = ["tts.generate", "tts.save", "tts.shift", "age_voice.compute", "lp.open_ratio", "lp.template", "lp.execute",
             "lp.source_crop", "lp.source_prep", "lp.appearance", "lp.kp_info", "lp.warp_decode", "lp.stitch", "lp.retarget_eye",
             "lp.parse_output", "lp.pasteback_mask", "lp.pasteback", "lp.write_video", "lp.finish",
             "mt.read", "mt.detect", "mt.vae_encode", "mt.parse", "mt.whisper", "mt.unet", "mt.vae_decode", "mt.blend", "mt.mux",
             "comp.read", "comp.segment", "comp.pack", "comp.encode", "comp.audio"]


def parse_timing(log_text: str, session6: str, request_id: str) -> dict | None:
    """The `[speak] <session6> <request id> <timeline> timing {json}` line of one request, or None."""
    pat = re.compile(r"^\[speak\] " + re.escape(session6) + " " + re.escape(request_id) + r" \S+ timing (\{.*\})\s*$", re.M)
    found = pat.findall(log_text)
    return json.loads(found[-1]) if found else None


def detect_share(report: dict) -> float | None:
    """MuseTalk face detection as a share of the line's wall time (the 25 % rule of spec lab-call-speed)."""
    total = report.get("total") or 0
    d = report.get("sub", {}).get("mt.detect")
    return None if not total or d is None else d / total


def table(report: dict, client_first_s: float | None = None, client_total_s: float | None = None) -> str:
    total = report.get("total") or 0.0
    lines = [f"state {report.get('state')}, total {total:.1f} s" + (f", client saw the first line after {client_first_s:.1f} s" if client_first_s else "")]
    lines.append("")
    lines.append("wall seconds per stage (queue waiting included)")
    stages = report.get("stages", {})
    for k in WALL_ORDER:
        if k in stages:
            lines.append(f"  {k:<16}{stages[k]:>7.1f} s  {100 * stages[k] / total:>4.0f} %" if total else f"  {k:<16}{stages[k]:>7.1f} s")
    lines.append("")
    lines.append("compute seconds per substage (a parent includes the ones under it: lp.execute, then the lp.* steps)")
    sub = report.get("sub", {})
    calls = report.get("calls", {})
    for k in SUB_ORDER + sorted(set(sub) - set(SUB_ORDER)):
        if k in sub:
            lines.append(f"  {k:<18}{sub[k]:>7.2f} s  {100 * sub[k] / total:>4.0f} %  x{calls.get(k, 0)}" if total else f"  {k:<18}{sub[k]:>7.2f} s")
    lines.append("")
    marks = report.get("marks", {})
    lines.append("marks (seconds since the request started): " + ", ".join(f"{k} {v:.1f} s" for k, v in marks.items()))
    lines.append(f"peak VRAM {report.get('vram_peak_gb')} GB   flags {report.get('flags')}")
    if report.get("batches"):
        lines.append(f"batch sizes (probed at warm-up): {report['batches']}")
    share = detect_share(report)
    if share is not None:
        lines.append(f"face detection is {100 * share:.0f} % of the line (the rule: over 25 % means try a thread pool first)")
    return "\n".join(lines)


class Lab:
    def __init__(self, port: int, token: str):
        self.base, self.token = f"http://127.0.0.1:{port}", token

    def call(self, path: str, data: dict | None = None, timeout: int = 600) -> bytes:
        body = None if data is None else json.dumps(data).encode()
        req = urllib.request.Request(self.base + path, data=body, headers={"X-Lab-Token": self.token, "Content-Type": "application/json"},
                                     method="POST" if data is not None else "GET")
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.read()


def newest_session(pattern: str = "/tmp/hauntspan/*/") -> tuple[str, str]:
    found = sorted(glob.glob(pattern), key=os.path.getmtime)
    if not found:
        raise SystemExit("no session yet: set up a future self in the app first")
    return os.path.basename(found[-1].rstrip("/")), found[-1]


def forget_line(session_dir: str, key: str) -> None:
    """Deletes what the lab cached for this line, so the next request renders it from scratch."""
    for p in Path(session_dir).glob("*"):
        if key in p.name:
            p.unlink(missing_ok=True)


def run(flags: dict | None = None, text: str = "You slept too little this week, and it shows.", timeline: str = "as_is",
        runs: int = 2, label: str = "run", port: int = 8000, token: str = "", log: str = "/content/lab_server.log",
        sessions: str = "/tmp/hauntspan/*/", save_clip_as: str | None = None, check: str | None = None, batches: dict | None = None) -> list[dict]:
    """Renders [text] [runs] times on the newest session with [flags] set, prints the table of each run and returns the reports."""
    sys.path.insert(0, str(Path(__file__).parent))
    from cache import clip_key
    lab = Lab(port, token)
    if flags:
        print("flags now:", json.loads(lab.call("/flags", flags)))
    else:
        print("flags:", json.loads(lab.call("/flags")))
    if batches:
        print("batch sizes now:", json.loads(lab.call("/batches", batches)))
    else:
        try:
            print("batch sizes:", json.loads(lab.call("/batches")))
        except Exception:      # noqa: BLE001 - an older lab without the route
            pass
    sid, sdir = newest_session(sessions)
    if check:
        # A local self-check of one task (e.g. "source_cache": the same face and motion rendered with the cache off and on, frames compared).
        res = json.loads(lab.call("/selfcheck", {"session_id": sid, "timeline": timeline, "name": check}, timeout=1800))
        print(f"===== self-check {check}\n" + json.dumps(res, indent=1))
        return []
    reports = []
    for n in range(1, runs + 1):
        rid = f"bench-{label}-{n}-{int(time.time()) % 100000}"
        forget_line(sdir, clip_key(sid, timeline, text))
        t0 = time.time()
        first = None
        url = None
        body = json.dumps({"session_id": sid, "timeline": timeline, "sentences": [text], "request_id": rid}).encode()
        req = urllib.request.Request(lab.base + "/speak", data=body, headers={"X-Lab-Token": token, "Content-Type": "application/json"}, method="POST")
        with urllib.request.urlopen(req, timeout=900) as r:
            for raw in r:
                if not raw.strip():
                    continue
                o = json.loads(raw)
                if "index" in o and first is None:
                    first = time.time() - t0
                    url = o.get("url")
                if o.get("done"):
                    break
        total = time.time() - t0
        time.sleep(0.5)
        rep = parse_timing(open(log, errors="replace").read()[-400000:], sid[:6], rid)
        print(f"\n===== {label}, run {n} of {runs}" + ("  (the first run after a restart also pays warm-up)" if n == 1 else ""))
        if rep is None:
            print(f"no timing line for {rid} in {log}: is the server's output going to that file?")
            continue
        rep["client_first_s"], rep["client_total_s"] = first, total
        print(table(rep, first, total))
        reports.append(rep)
        if save_clip_as and url and n == runs:
            dest = Path("/content/compare"); dest.mkdir(exist_ok=True)
            req = urllib.request.Request(lab.base + url, headers={"X-Lab-Token": token})
            with urllib.request.urlopen(req, timeout=120) as r, open(dest / f"{save_clip_as}.mp4", "wb") as f:
                shutil.copyfileobj(r, f)
            print(f"saved the clip: /content/compare/{save_clip_as}.mp4")
    Path(f"/content/bench_{label}.json").write_text(json.dumps(reports, indent=1)) if Path("/content").exists() else None
    return reports



