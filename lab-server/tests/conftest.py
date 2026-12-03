"""Shared test setup. The suite was written for the word-timed motion path; idle_lipsync (on in the lab since 3 Dec) is turned off
here so those tests keep checking that path, and tests/test_idle_lipsync.py turns it on for its own checks."""
import os

os.environ.setdefault("LAB_IDLE_LIPSYNC", "0")

import flags  # noqa: E402  (after the environment is set, so the defaults load with it)

flags.reset()
