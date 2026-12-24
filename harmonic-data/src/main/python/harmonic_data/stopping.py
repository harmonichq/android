"""Stopping a calculation partway, when Harmonic leaves the screen (#152).

A calculation is one long call into the engine, so the app cannot stop it from outside
by itself. ``allow(False)`` raises ``Stopped`` inside the running one, and refuses any
that starts until ``allow(True)``. A calculation only reads the store, and an answer is
saved in one transaction once it is whole, so stopping one loses only its work.

``Stopped`` can arrive between any two steps of the thread it is raised in, and one that
arrived while a lock was being taken would leave it taken. So each calculation runs on a
thread of its own, which can be stopped only while it calculates: not while Python starts or
ends the thread, nor while what is running is noted, which the thread that waits does.

``Stopped`` is a ``BaseException`` so the engine's own ``except Exception`` handlers,
which stand in for one failed part, do not take it for one.
"""

from __future__ import annotations

import ctypes
import sys
import threading
import time


class Stopped(BaseException):
    """The calculation was stopped: Harmonic left the screen."""


_lock = threading.Lock()
_allowed = True
_running: threading.Thread | None = None  # the running calculation
_spent = 0.0  # seconds of processor time, of all the calculations there have been


def spent_ms() -> int:
    """The processor time of every calculation since Python started, in milliseconds. Each runs on a thread of
    its own, so the thread that asks for one does not spend it."""
    return round(_spent * 1000)


def allow(on: bool) -> None:
    global _allowed
    with _lock:
        _allowed = on
        if not on and _running is not None:
            _running.stop()
    # With it comes the engine, slow to load. While it loads it is there without its functions, and holds nothing.
    let_go = getattr(sys.modules.get("harmonic_data.shared_reads"), "let_go", None)
    if not on and let_go is not None:
        let_go()  # a read waiting between its parts does not hold the history in memory


class _Calculation(threading.Thread):
    def __init__(self, calculate, args):
        super().__init__(name="harmonic calculation", daemon=True)
        self._calculate, self._args = calculate, args
        self._may_stop = []  # holds one item while a stop may be raised; whoever takes it decides
        self._stop_raised = False
        self.answer, self.failure = None, Stopped()  # until it ends some other way
        self.spent = 0.0

    def stop(self) -> None:
        try:
            self._may_stop.pop()
        except IndexError:
            return  # it has not begun, or has its answer
        ctypes.pythonapi.PyThreadState_SetAsyncExc(ctypes.c_ulong(self.ident), ctypes.py_object(Stopped))
        self._stop_raised = True

    def run(self):
        try:
            self._may_stop.append(None)
            try:
                if _allowed:
                    answer, failure = self._calculate(*self._args), None
                else:  # Harmonic left before the line above, when there was nothing to stop yet
                    answer, failure = None, Stopped()
            except Stopped:
                return
            except BaseException as e:  # raised again where the answer is waited for
                answer, failure = None, e
            try:
                self._may_stop.pop()
            except IndexError:  # a stop is on its way: it arrives here, not once this has ended
                while not self._stop_raised:
                    time.sleep(0.001)
                time.sleep(0)
            self.answer, self.failure = answer, failure
        except Stopped:
            pass
        finally:
            self.spent = time.thread_time()


def stoppable(calculate, *args):
    """``calculate(*args)``, or ``Stopped`` when Harmonic is off screen or leaves it meanwhile.
    The app runs one calculation at a time (``Turns``)."""
    global _running, _spent
    calculation = _Calculation(calculate, args)
    with _lock:
        if not _allowed:
            raise Stopped
        calculation.start()
        _running = calculation
    calculation.join()
    with _lock:
        _running = None
        _spent += calculation.spent
    if calculation.failure is not None:
        raise calculation.failure
    return calculation.answer
