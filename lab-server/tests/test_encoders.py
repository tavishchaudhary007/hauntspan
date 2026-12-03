"""Spec lab-call-speed SP-5 (task 9): NVENC with a libx264 way out, on a fake ffmpeg (no ffmpeg or GPU needed)."""
import io
import subprocess

import cv2
import numpy as np
import pytest

import composite
import encoders as enc


NVENC_MISSING = "[h264_nvenc @ 0x1] Cannot load libnvidia-encode.so.1\n[h264_nvenc @ 0x1] The minimum required Nvidia driver for nvenc is 470\n"


def test_the_probe_says_yes_or_gives_the_first_line_of_why_not():
    assert enc.probe_nvenc(lambda cmd: (0, "")) == (True, "ok")
    ok, why = enc.probe_nvenc(lambda cmd: (1, NVENC_MISSING))
    assert ok is False and why == "[h264_nvenc @ 0x1] Cannot load libnvidia-encode.so.1"
    assert enc.probe_nvenc(lambda cmd: (1, "")) == (False, "ffmpeg failed")

    def no_ffmpeg(cmd):
        raise FileNotFoundError("ffmpeg")

    assert enc.probe_nvenc(no_ffmpeg) == (False, "FileNotFoundError")


def test_the_probe_command_is_one_tiny_encode_that_writes_nothing():
    seen = []
    enc.probe_nvenc(lambda cmd: seen.append(cmd) or (0, ""))
    cmd = seen[0]
    assert "h264_nvenc" in cmd and cmd[-3:] == ["-f", "null", "-"] and "-frames:v" in cmd


def test_it_asks_ffmpeg_once_and_picks_nvenc_only_when_it_is_there_and_on(capsys):
    asked = []
    e = enc.Encoder(run=lambda cmd: asked.append(1) or (0, ""))
    assert e.current() == "h264_nvenc" and e.current() == "h264_nvenc" and len(asked) == 1
    assert "[encoder] h264_nvenc" in capsys.readouterr().out
    off = enc.Encoder(run=lambda cmd: (0, ""), enabled=lambda: False)
    assert off.current() == "libx264"                                  # the flag off
    missing = enc.Encoder(run=lambda cmd: (1, NVENC_MISSING))
    assert missing.current() == "libx264" and "nvenc not available: [h264_nvenc @ 0x1] Cannot load" in missing.describe()


def test_the_nvenc_command_keeps_the_size_pixel_format_and_faststart_of_the_libx264_one():
    n, x = enc.nvenc_args(18), enc.LIBX264
    assert n[n.index("-cq") + 1] == "18" and n[n.index("-pix_fmt") + 1] == "yuv420p" == x[x.index("-pix_fmt") + 1]
    assert "+faststart" in n and "+faststart" in x and "h264_nvenc" in n and "libx264" in x
    assert "-crf" in x and "-crf" not in n


def test_a_clip_that_nvenc_cannot_encode_is_encoded_again_with_libx264_and_nvenc_is_left_off_after_three(capsys):
    e = enc.Encoder(run=lambda cmd: (0, ""), max_failures=3)
    calls = []

    def encode(name, args):
        calls.append(name)
        if name == "h264_nvenc":
            raise RuntimeError("ffmpeg exit 1: OpenEncodeSessionEx failed")
        return "ok"

    for _ in range(3):
        assert e.run(encode) == "ok"
    assert calls == ["h264_nvenc", "libx264"] * 3 and e.failures == 3
    assert e.run(encode) == "ok" and calls[-1] == "libx264" and len(calls) == 7      # NVENC no longer tried
    out = capsys.readouterr().out
    assert "this clip fell back to libx264" in out and "NVENC is left off now" in out
    assert e.used == {"h264_nvenc": 0, "libx264": 4}


def test_a_libx264_failure_is_not_hidden():
    e = enc.Encoder(run=lambda cmd: (1, NVENC_MISSING))
    with pytest.raises(RuntimeError):
        e.run(lambda name, args: (_ for _ in ()).throw(RuntimeError("disk full")))


def test_mux_copies_the_picture_or_re_encodes_it():
    assert enc.mux_args(True)[:2] == ["-c:v", "copy"] and "libx264" not in enc.mux_args(True)
    assert enc.mux_args(False)[:2] == ["-c:v", "libx264"] and "-shortest" in enc.mux_args(True) and "-shortest" in enc.mux_args(False)


# ---------------------------------------------------------------- the real Compositor._encode with a fake ffmpeg process

class FakePopen:
    """Stands in for the ffmpeg process: records the command and the bytes written, and exits with a chosen code."""
    log: list = []
    nvenc_exit = 1

    def __init__(self, cmd, stdin=None, stderr=None):
        self.cmd, self.written = cmd, 0
        self.stdin = io.BytesIO()
        self.stdin.close = lambda: None                      # keep the buffer readable
        self.stderr = io.BytesIO(NVENC_MISSING.encode() if "h264_nvenc" in cmd else b"")
        self.code = FakePopen.nvenc_exit if "h264_nvenc" in cmd else 0
        FakePopen.log.append(self)

    def wait(self):
        return self.code

    def kill(self):
        self.killed = True


def tiny_video(path, frames=5):
    w = cv2.VideoWriter(str(path), cv2.VideoWriter_fourcc(*"mp4v"), 25, (64, 80))
    for i in range(frames):
        w.write(np.full((80, 64, 3), 40 * i, np.uint8))
    w.release()
    return path


def make_compositor(available: bool):
    c = object.__new__(composite.Compositor)                 # no MediaPipe here: the mask is a fixed matte
    c.mask = lambda bgr: np.ones(bgr.shape[:2], np.float32)
    c.encoder = enc.Encoder(run=lambda cmd: (0 if available else 1, "" if available else NVENC_MISSING))
    return c


def test_the_composite_uses_nvenc_when_it_is_there_and_libx264_when_it_is_not(tmp_path, monkeypatch):
    monkeypatch.setattr(composite.subprocess, "Popen", FakePopen)
    video = tiny_video(tmp_path / "p.mp4")
    FakePopen.log = []
    FakePopen.nvenc_exit = 0
    make_compositor(True).composite(video, None, tmp_path / "out.mp4")
    assert [("h264_nvenc" in p.cmd) for p in FakePopen.log] == [True]
    packed = len(FakePopen.log[0].stdin.getvalue())
    assert packed == 5 * composite.PACKED_W * composite.PACKED_H * 3          # five packed 1440x1280 frames, same packing as before
    FakePopen.log = []
    make_compositor(False).composite(video, None, tmp_path / "out.mp4")
    assert [("libx264" in p.cmd) for p in FakePopen.log] == [True] and "h264_nvenc" not in FakePopen.log[0].cmd


def test_when_nvenc_fails_on_a_clip_the_composite_encodes_it_again_with_libx264(tmp_path, monkeypatch):
    monkeypatch.setattr(composite.subprocess, "Popen", FakePopen)
    FakePopen.nvenc_exit = 1
    FakePopen.log = []
    video = tiny_video(tmp_path / "p.mp4")
    comp = make_compositor(True)
    out = comp.composite(video, None, tmp_path / "out.mp4")
    assert out == tmp_path / "out.mp4"
    assert ["h264_nvenc" in p.cmd for p in FakePopen.log] == [True, False]       # NVENC tried, then libx264 for the same clip
    assert getattr(FakePopen.log[0], "killed", False) and comp.encoder.failures == 1
    assert len(FakePopen.log[1].stdin.getvalue()) == 5 * composite.PACKED_W * composite.PACKED_H * 3      # the whole clip, from frame 0
    FakePopen.nvenc_exit = 0
