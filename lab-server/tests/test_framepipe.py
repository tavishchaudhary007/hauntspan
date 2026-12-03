"""Spec lab-call-speed tasks 17-18: the bounded frame queue keeps order, never grows past its bound, and stops cleanly on an error or a cancel."""
import threading
import time

import pytest

import framepipe


def test_frames_arrive_in_order_overlapped_and_sequential():
    got = []
    assert framepipe.run_overlapped(iter(range(50)), lambda it: [got.append(x) or x for x in it], maxsize=3) == list(range(50))
    assert got == list(range(50))
    assert framepipe.run_sequential(iter(range(10)), lambda it: list(it)) == list(range(10))


def test_the_queue_is_bounded_and_work_really_overlaps():
    made, eaten = [], []
    live = {"max": 0}

    def frames():
        for i in range(20):
            made.append(i)
            live["max"] = max(live["max"], len(made) - len(eaten))
            time.sleep(0.01)
            yield i

    def slow(it):
        for x in it:
            time.sleep(0.02)
            eaten.append(x)
        return len(eaten)

    t0 = time.time()
    assert framepipe.run_overlapped(frames(), slow, maxsize=2) == 20
    took = time.time() - t0
    assert live["max"] <= 2 + 3                      # queue 2, one in the producer's hand, one in the consumer's
    assert took < 0.01 * 20 + 0.02 * 20 - 0.05        # less than the two jobs one after the other


def test_a_cancel_in_the_producer_stops_the_consumer_and_is_raised():
    class Cancel(Exception):
        pass

    n = {"i": 0}

    def check():
        n["i"] += 1
        if n["i"] == 5:
            raise Cancel()

    seen = []
    with pytest.raises(Cancel):
        framepipe.run_overlapped(iter(range(100)), lambda it: [seen.append(x) for x in it], maxsize=2, check=check)
    assert len(seen) <= 5
    assert not [t for t in threading.enumerate() if t.name == "frame-consumer"]


def test_an_error_in_the_consumer_is_raised_and_does_not_hang_the_producer():
    def bad(it):
        for x in it:
            if x == 3:
                raise ValueError("encoder died")

    t0 = time.time()
    with pytest.raises(ValueError):
        framepipe.run_overlapped(iter(range(1000)), bad, maxsize=1)
    assert time.time() - t0 < 5
