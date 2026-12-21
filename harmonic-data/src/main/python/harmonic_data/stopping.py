"""Stopping a calculation partway, when Harmonic leaves the screen (#152).

A calculation is one long call into the engine, so the app cannot stop it from outside
by itself. ``allow(False)`` raises ``Stopped`` inside the running one, and refuses any
that starts until ``allow(True)``. A calculation only reads the store, and an answer is
saved in one transaction once it is whole, so stopping one loses only its work.

Each calculation runs on a thread of its own. ``Stopped`` can arrive between any two steps
of the thread it is raised in, so that thread does nothing but calculate: what is running is
noted, and the answer handed over, by the thread that waits for it.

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
_running: threading.Thread | None = None  # the running calculation


def allow(on: bool) -> None:
    global _allowed
    with _lock:
        _allowed = on
        if not on and _running is not None and _running.is_alive():
            ctypes.pythonapi.PyThreadState_SetAsyncExc(ctypes.c_ulong(_running.ident), ctypes.py_object(Stopped))
    reads = sys.modules.get("harmonic_data.shared_reads")  # with it comes the engine, slow to load
    if not on and reads is not None:
        reads.let_go()  # a read waiting between its parts does not hold the history in memory


class _Calculation(threading.Thread):
    def __init__(self, calculate, args):
        super().__init__(name="harmonic calculation", daemon=True)
        self._calculate, self._args = calculate, args
        self.answer, self.failure = None, Stopped()  # until it ends some other way

    def run(self):
        try:
            answer, failure = self._calculate(*self._args), None
        except BaseException as e:  # raised again where the answer is waited for
            answer, failure = None, e
        self.answer, self.failure = answer, failure


def stoppable(calculate, *args):
    """``calculate(*args)``, or ``Stopped`` when Harmonic is off screen or leaves it meanwhile.
    The app runs one calculation at a time (``Turns``)."""
    global _running
    calculation = _Calculation(calculate, args)
    with _lock:
        if not _allowed:
            raise Stopped
        calculation.start()
        _running = calculation
    calculation.join()
    with _lock:
        _running = None
    if calculation.failure is not None:
        raise calculation.failure
    return calculation.answer
