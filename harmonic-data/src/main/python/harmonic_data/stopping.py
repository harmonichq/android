"""Stopping a calculation partway, when Harmonic leaves the screen (#152).

A calculation is one long call into the engine, so the app cannot stop it from outside
by itself. ``allow(False)`` raises ``Stopped`` inside the running one, and refuses any
that starts until ``allow(True)``. A calculation only reads the store, and an answer is
saved in one transaction once it is whole, so stopping one loses only its work.

``Stopped`` is a ``BaseException`` so the engine's own ``except Exception`` handlers,
which stand in for one failed part, do not take it for one.
"""

from __future__ import annotations

import ctypes
import sys
import threading


class Stopped(BaseException):
    """The calculation was stopped: Harmonic left the screen."""


_lock = threading.Lock()
_allowed = True
_running: int | None = None  # the thread a calculation is running on


def allow(on: bool) -> None:
    global _allowed
    with _lock:
        _allowed = on
        if not on and _running is not None:
            _raise(_running, Stopped)
    reads = sys.modules.get("harmonic_data.shared_reads")  # with it comes the engine, slow to load
    if not on and reads is not None:
        reads.let_go()  # a read waiting between its parts does not hold the history in memory


def _raise(thread: int, exception) -> None:
    ctypes.pythonapi.PyThreadState_SetAsyncExc(
        ctypes.c_ulong(thread), ctypes.py_object(exception) if exception else None)


def _end() -> None:
    """The calculation is over: one asked to stop as it ended is not left waiting for this thread."""
    global _running
    while True:
        try:
            with _lock:
                if _running == threading.get_ident():
                    _running = None
                    _raise(threading.get_ident(), None)
            return
        except Stopped:
            pass  # it arrived here, after the calculation: end again


def stoppable(calculate, *args):
    """``calculate(*args)``, or ``Stopped`` when Harmonic is off screen or leaves it meanwhile.
    The app runs one calculation at a time (``Turns``)."""
    global _running
    try:
        with _lock:
            if not _allowed:
                raise Stopped
            _running = threading.get_ident()
        return calculate(*args)
    finally:
        _end()
